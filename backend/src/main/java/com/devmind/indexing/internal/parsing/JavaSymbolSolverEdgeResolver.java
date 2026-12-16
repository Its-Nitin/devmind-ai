package com.devmind.indexing.internal.parsing;

import com.devmind.indexing.internal.domain.EdgeProvenance;
import com.devmind.indexing.internal.domain.EdgeRelation;
import com.devmind.indexing.internal.domain.EdgeResolver;
import com.devmind.indexing.internal.domain.EdgeStats;
import com.devmind.indexing.internal.domain.ResolvedEdge;
import com.devmind.indexing.internal.domain.SymbolRef;
import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ParserConfiguration.LanguageLevel;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.PackageDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.MethodReferenceExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.stmt.ExplicitConstructorInvocationStmt;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.resolution.TypeSolver;
import com.github.javaparser.resolution.declarations.ResolvedMethodLikeDeclaration;
import com.github.javaparser.resolution.declarations.ResolvedReferenceTypeDeclaration;
import com.github.javaparser.resolution.types.ResolvedType;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.CombinedTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.JavaParserTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Edges through JavaParser's symbol solver (ADR-0004, M5 step 1). The revision's files are written to a temporary
 * directory, laid out by path, so the solver can find types by package; it's deleted when the run ends. Types resolve
 * against the revision's own source and the JDK only: DevMind never builds the target, and its own classpath must not
 * leak into the result. When resolution fails, a call is matched by name and arity, and a type by simple name, within
 * the revision; exactly one candidate makes a {@code STATIC_NAME_MATCH} edge, anything else an unresolved one. Once
 * every file is done, methods get {@code OVERRIDES} edges to the methods of revision supertypes they override (M5
 * step 2).
 */
public final class JavaSymbolSolverEdgeResolver implements EdgeResolver {

    static final String VERSION = "edges-2"; // edges-2: OVERRIDES (M5 step 2)

    /** Prefix of the per-run temporary directory. */
    static final String TEMP_PREFIX = "devmind-edges-";

    private static final LanguageLevel LANGUAGE_LEVEL = LanguageLevel.JAVA_26;

    private static final Logger log = LoggerFactory.getLogger(JavaSymbolSolverEdgeResolver.class);

    private final Clock clock;
    private final Duration fileBudget;

    /**
     * @param fileBudget resolution time per file; past it, the file's remaining call sites and types are matched by
     *     name, which is fast. Checked between resolutions, so one slow resolution can still run over.
     */
    public JavaSymbolSolverEdgeResolver(Clock clock, Duration fileBudget) {
        this.clock = clock;
        this.fileBudget = fileBudget;
    }

    @Override
    public String version() {
        return VERSION;
    }

    @Override
    public EdgeResolution resolve(List<Source> sources, Progress progress) {
        Path root;
        try {
            root = Files.createTempDirectory(TEMP_PREFIX).toRealPath();
        } catch (IOException ex) {
            log.error(
                    "Edge resolution can't create its temporary directory: {}",
                    ex.getClass().getName());
            return new EdgeResolution(List.of(), Counts.failedAll(sources.size()), false);
        }
        try {
            return new Run(root, sources).resolve(progress);
        } finally {
            delete(root);
        }
    }

    private static ParserConfiguration configuration() {
        return new ParserConfiguration().setLanguageLevel(LANGUAGE_LEVEL);
    }

    private static void delete(Path root) {
        try (Stream<Path> entries = Files.walk(root)) {
            for (Path entry : entries.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(entry);
            }
        } catch (IOException | UncheckedIOException ex) {
            log.warn(
                    "Edge resolution couldn't delete its temporary directory: {}",
                    ex.getClass().getName());
        }
    }

    /** One revision's resolution. Single use. */
    private final class Run {

        private final Path root;
        private final List<Source> sources;
        private final Counts counts;
        private final Map<EdgeKey, ResolvedEdge> edges = new LinkedHashMap<>();

        /** Methods by {@code name/argc}, methods by name, and types by simple and qualified name. */
        private final Map<String, List<SymbolRef>> methodsByArity = new HashMap<>();

        private final Map<String, List<SymbolRef>> methodsByName = new HashMap<>();
        private final Map<String, List<SymbolRef>> typesBySimpleName = new HashMap<>();
        private final Map<String, List<SymbolRef>> typesByQualifiedName = new HashMap<>();

        /** Each type's instance methods that a subtype can override, by signature ({@code find(int)}). */
        private final Map<SymbolRef, Map<String, Declared>> overridable = new HashMap<>();

        Run(Path root, List<Source> sources) {
            this.root = root;
            this.sources = sources;
            this.counts = new Counts(sources.size());
        }

        EdgeResolution resolve(Progress progress) {
            Map<String, CompilationUnit> units = parseAll();
            units.forEach(this::indexDeclarations);
            JavaSymbolSolver solver = new JavaSymbolSolver(typeSolver(units));
            int done = 0;
            for (Map.Entry<String, CompilationUnit> unit : units.entrySet()) {
                solver.inject(unit.getValue());
                resolveFile(unit.getKey(), unit.getValue());
                done++;
                if (!progress.fileDone(done, units.size())) {
                    return new EdgeResolution(List.of(), counts.stats(edges.size()), true);
                }
            }
            overrides();
            return new EdgeResolution(List.copyOf(edges.values()), counts.stats(edges.size()), false);
        }

        /** Writes every usable source under the root and parses it from there, so its nodes know their file. */
        private Map<String, CompilationUnit> parseAll() {
            Map<String, CompilationUnit> units = new LinkedHashMap<>();
            JavaParser parser = new JavaParser(configuration());
            for (Source source : sources) {
                Path file = root.resolve(source.path()).normalize();
                if (!file.startsWith(root) || !source.path().endsWith(".java")) {
                    counts.filesFailed++;
                    continue;
                }
                try {
                    Files.createDirectories(Objects.requireNonNull(file.getParent(), "a file has a parent"));
                    Files.writeString(file, source.content(), StandardCharsets.UTF_8);
                    ParseResult<CompilationUnit> result = parser.parse(file);
                    if (result.isSuccessful() && result.getResult().isPresent()) {
                        units.put(source.path(), result.getResult().orElseThrow());
                    } else {
                        counts.filesFailed++;
                        Files.delete(file); // the type solver would parse it again and fail again
                    }
                } catch (IOException | RuntimeException ex) {
                    counts.filesFailed++;
                    log.warn(
                            "Edge resolution skipped {}: {}",
                            source.path(),
                            ex.getClass().getName());
                }
            }
            return units;
        }

        /** The JDK, then one source solver per source root (the directory above the package path). */
        private TypeSolver typeSolver(Map<String, CompilationUnit> units) {
            Set<Path> roots = new LinkedHashSet<>();
            units.forEach((path, unit) -> sourceRoot(path, unit).ifPresent(roots::add));
            List<TypeSolver> solvers = new ArrayList<>();
            solvers.add(new ReflectionTypeSolver(true));
            roots.forEach(sourceRoot -> solvers.add(new JavaParserTypeSolver(sourceRoot, configuration())));
            return new CombinedTypeSolver(solvers);
        }

        /** {@code src/main/java} for {@code src/main/java/com/acme/A.java} in package {@code com.acme}. */
        private Optional<Path> sourceRoot(String path, CompilationUnit unit) {
            Path directory = Objects.requireNonNull(root.resolve(path).getParent(), "a file has a parent");
            String packagePath = unit.getPackageDeclaration()
                    .map(PackageDeclaration::getNameAsString)
                    .map(name -> name.replace('.', '/'))
                    .orElse("");
            if (packagePath.isEmpty()) {
                return Optional.of(directory);
            }
            if (!directory.endsWith(packagePath)) {
                return Optional.empty(); // a file outside its package's directory: no solver can find it by package
            }
            Path sourceRoot = directory;
            for (int i = 0; i < Path.of(packagePath).getNameCount(); i++) {
                sourceRoot = Objects.requireNonNull(sourceRoot.getParent(), "ends with the package path");
            }
            return sourceRoot.startsWith(root) ? Optional.of(sourceRoot) : Optional.empty();
        }

        private void indexDeclarations(String path, CompilationUnit unit) {
            for (MethodDeclaration method : unit.findAll(MethodDeclaration.class)) {
                SymbolKeys.enclosing(method).ifPresent(key -> {
                    SymbolRef ref = new SymbolRef(path, key);
                    String name = method.getNameAsString();
                    add(methodsByArity, name + "/" + method.getParameters().size(), ref);
                    add(methodsByName, name, ref);
                    if (!method.isStatic()
                            && !method.isPrivate()
                            && method.getParentNode().orElse(null) instanceof TypeDeclaration<?> type) {
                        SymbolKeys.enclosing(type)
                                .filter(typeKey -> SymbolKeys.isDeclaration(type))
                                .ifPresent(typeKey -> overridable
                                        .computeIfAbsent(new SymbolRef(path, typeKey), t -> new HashMap<>())
                                        .put(
                                                key.substring(key.indexOf('#') + 1),
                                                new Declared(ref, line(method.getName()))));
                    }
                });
            }
            for (TypeDeclaration<?> type : unit.findAll(TypeDeclaration.class)) {
                SymbolKeys.enclosing(type)
                        .filter(key -> SymbolKeys.isDeclaration(type))
                        .ifPresent(key -> {
                            SymbolRef ref = new SymbolRef(path, key);
                            add(typesBySimpleName, type.getNameAsString(), ref);
                            add(typesByQualifiedName, key, ref);
                        });
            }
        }

        private void resolveFile(String path, CompilationUnit unit) {
            FileRun file = new FileRun(path, clock.instant());
            List<ResolvedEdge> found = new ArrayList<>();
            try {
                supertypes(file, unit, found);
                imports(file, unit, found);
                calls(file, unit, found);
                references(file, unit, found);
            } catch (RuntimeException | StackOverflowError ex) {
                counts.filesFailed++;
                log.warn(
                        "Edge resolution failed for {}: {}", path, ex.getClass().getName());
                return; // a file's edges are all or nothing
            }
            if (file.overBudget) {
                counts.filesOverBudget++;
            }
            found.forEach(this::merge);
        }

        private void supertypes(FileRun file, CompilationUnit unit, List<ResolvedEdge> found) {
            for (TypeDeclaration<?> type : unit.findAll(TypeDeclaration.class)) {
                Optional<String> key = SymbolKeys.enclosing(type).filter(k -> SymbolKeys.isDeclaration(type));
                if (key.isEmpty()) {
                    continue;
                }
                SymbolRef source = new SymbolRef(file.path, key.orElseThrow());
                switch (type) {
                    case ClassOrInterfaceDeclaration declaration -> {
                        declaration
                                .getExtendedTypes()
                                .forEach(supertype ->
                                        found.add(typeEdge(file, source, supertype, EdgeRelation.EXTENDS)));
                        declaration
                                .getImplementedTypes()
                                .forEach(supertype ->
                                        found.add(typeEdge(file, source, supertype, EdgeRelation.IMPLEMENTS)));
                    }
                    case RecordDeclaration record ->
                        record.getImplementedTypes()
                                .forEach(supertype ->
                                        found.add(typeEdge(file, source, supertype, EdgeRelation.IMPLEMENTS)));
                    case EnumDeclaration declaration ->
                        declaration
                                .getImplementedTypes()
                                .forEach(supertype ->
                                        found.add(typeEdge(file, source, supertype, EdgeRelation.IMPLEMENTS)));
                    default -> {
                        // annotation types have no supertypes
                    }
                }
            }
        }

        /** The file's first type imports each revision type named by a single-type or static import. */
        private void imports(FileRun file, CompilationUnit unit, List<ResolvedEdge> found) {
            if (unit.getTypes().isEmpty()) {
                return;
            }
            Optional<String> owner = SymbolKeys.enclosing(unit.getType(0));
            if (owner.isEmpty()) {
                return;
            }
            SymbolRef source = new SymbolRef(file.path, owner.orElseThrow());
            for (ImportDeclaration declaration : unit.getImports()) {
                if (declaration.isAsterisk()) {
                    continue; // a package, not a type
                }
                String name = declaration.getNameAsString();
                String type = declaration.isStatic() ? name.substring(0, Math.max(0, name.lastIndexOf('.'))) : name;
                List<SymbolRef> candidates = typesByQualifiedName.getOrDefault(type, List.of());
                if (candidates.size() == 1) {
                    found.add(new ResolvedEdge(
                            source,
                            candidates.getFirst(),
                            null,
                            EdgeRelation.IMPORTS,
                            EdgeProvenance.STATIC_RESOLVED,
                            line(declaration)));
                }
            }
        }

        private void calls(FileRun file, CompilationUnit unit, List<ResolvedEdge> found) {
            for (MethodCallExpr call : unit.findAll(MethodCallExpr.class)) {
                callEdge(
                                file,
                                call,
                                call::resolve,
                                call.getNameAsString(),
                                call.getArguments().size())
                        .ifPresent(found::add);
            }
            for (MethodReferenceExpr reference : unit.findAll(MethodReferenceExpr.class)) {
                callEdge(file, reference, reference::resolve, reference.getIdentifier(), -1)
                        .ifPresent(found::add);
            }
            for (ObjectCreationExpr creation : unit.findAll(ObjectCreationExpr.class)) {
                creationEdge(file, creation).ifPresent(found::add);
            }
            for (ExplicitConstructorInvocationStmt invocation : unit.findAll(ExplicitConstructorInvocationStmt.class)) {
                String name = invocation.isThis() ? "this" : "super";
                callEdge(
                                file,
                                invocation,
                                invocation::resolve,
                                name,
                                invocation.getArguments().size())
                        .ifPresent(found::add);
            }
        }

        /**
         * A call site's edge. A call outside any symbol (none in Java that parses) has none.
         *
         * @param arity -1 for a method reference, which is matched by name alone
         */
        private Optional<ResolvedEdge> callEdge(
                FileRun file,
                Node site,
                Supplier<? extends ResolvedMethodLikeDeclaration> resolution,
                String name,
                int arity) {
            Optional<String> sourceKey = SymbolKeys.enclosing(site);
            if (sourceKey.isEmpty()) {
                return Optional.empty();
            }
            counts.callSites++;
            SymbolRef source = new SymbolRef(file.path, sourceKey.orElseThrow());
            int line = line(site);
            if (file.withinBudget()) {
                Optional<ResolvedMethodLikeDeclaration> resolved = attempt(resolution);
                if (resolved.isPresent()) {
                    ResolvedMethodLikeDeclaration method = resolved.orElseThrow();
                    Optional<SymbolRef> target = methodTarget(method);
                    if (target.isPresent()) {
                        counts.resolved++;
                        return Optional.of(edge(source, target.orElseThrow(), EdgeRelation.CALLS, line));
                    }
                    counts.external++;
                    return Optional.of(new ResolvedEdge(
                            source,
                            null,
                            qualifiedSignature(method),
                            EdgeRelation.CALLS,
                            EdgeProvenance.STATIC_RESOLVED,
                            line));
                }
                Optional<SymbolRef> accessor = recordAccessor(site);
                if (accessor.isPresent()) {
                    counts.resolved++;
                    return Optional.of(edge(source, accessor.orElseThrow(), EdgeRelation.CALLS, line));
                }
            }
            return Optional.of(fallback(source, site, name, arity, line));
        }

        /**
         * A call the solver couldn't resolve, matched by the names written in the source (M5 step 1, owner decision
         * 2026-12-16). Library calls are told apart first, so they don't count as misses: a constructor of a type the
         * revision doesn't have, a receiver whose declared type it doesn't have, a static import from such a type.
         * Otherwise the call is matched by name and arity, narrowed to the receiver's declared type when it's known
         * and declares a candidate. One candidate makes a {@code STATIC_NAME_MATCH} edge. Without exactly one, a call
         * on what a library call returned ({@code mockMvc.perform(..).andExpect(..)}) is a library call; anything else
         * is unresolved. A unique candidate wins over that rule, because a library can return a revision type
         * ({@code owners.get(0).getName()}).
         */
        private ResolvedEdge fallback(SymbolRef source, Node site, String name, int arity, int line) {
            String call = name + "/" + (arity < 0 ? "*" : arity);
            if (site instanceof ObjectCreationExpr) {
                List<SymbolRef> types = typesBySimpleName.getOrDefault(name, List.of());
                return types.isEmpty() ? external(source, call, line) : nameMatched(source, types, call, line);
            }
            List<SymbolRef> candidates = arity < 0
                    ? methodsByName.getOrDefault(name, List.of())
                    : methodsByArity.getOrDefault(call, List.of());
            Optional<String> receiver = WrittenTypes.receiverType(site);
            if (receiver.isPresent()) {
                String type = receiver.orElseThrow();
                if (!typesBySimpleName.containsKey(type)) {
                    return external(source, type + "." + call, line);
                }
                List<SymbolRef> declaredThere = candidates.stream()
                        .filter(candidate -> WrittenTypes.simpleTypeName(candidate.symbolKey())
                                .equals(type))
                        .toList();
                if (!declaredThere.isEmpty()) {
                    candidates = declaredThere;
                }
            } else if (WrittenTypes.isUnqualified(site)) {
                Optional<String> library =
                        WrittenTypes.libraryStaticImport(site, name, typesByQualifiedName::containsKey);
                boolean declaredHere = candidates.stream()
                        .anyMatch(candidate -> candidate.path().equals(source.path()));
                if (library.isPresent() && !declaredHere) {
                    String type = library.orElseThrow();
                    return external(source, type.isEmpty() ? call : type + "." + call, line);
                }
            }
            if (candidates.size() != 1
                    && WrittenTypes.chainRoot(site).filter(this::isLibrary).isPresent()) {
                return external(source, call, line);
            }
            return nameMatched(source, candidates, call, line);
        }

        /**
         * Whether the start of a call chain is library code by its written names: a statically imported library
         * call, a constructor of a type the revision doesn't have, or a receiver declared with such a type. Anything
         * else, an in-repo receiver included, may return a library type or a revision type, so it says nothing.
         */
        private boolean isLibrary(Expression root) {
            return switch (root) {
                case MethodCallExpr call
                when call.getScope().isEmpty() ->
                    WrittenTypes.libraryStaticImport(call, call.getNameAsString(), typesByQualifiedName::containsKey)
                            .isPresent();
                case ObjectCreationExpr creation ->
                    !typesBySimpleName.containsKey(creation.getType().getNameAsString());
                default ->
                    WrittenTypes.declaredTypeOf(root)
                            .filter(type -> !typesBySimpleName.containsKey(type))
                            .isPresent();
            };
        }

        private ResolvedEdge external(SymbolRef source, String targetRef, int line) {
            counts.external++;
            return new ResolvedEdge(
                    source, null, targetRef, EdgeRelation.CALLS, EdgeProvenance.STATIC_NAME_MATCH, line);
        }

        /**
         * The record for a call of one of its implicit accessors ({@code pet.name()}), which this solver version
         * doesn't resolve: the receiver's type is a record of the revision with a component of that name.
         */
        private Optional<SymbolRef> recordAccessor(Node site) {
            if (!(site instanceof MethodCallExpr call)
                    || !call.getArguments().isEmpty()
                    || call.getScope().isEmpty()) {
                return Optional.empty();
            }
            return attempt(() -> call.getScope().orElseThrow().calculateResolvedType())
                    .filter(ResolvedType::isReferenceType)
                    .flatMap(type -> type.asReferenceType().getTypeDeclaration())
                    .flatMap(declaration -> attempt(declaration::toAst).flatMap(node -> node))
                    .filter(RecordDeclaration.class::isInstance)
                    .map(RecordDeclaration.class::cast)
                    .filter(record -> record.getParameters().stream()
                            .anyMatch(component -> component.getNameAsString().equals(call.getNameAsString())))
                    .flatMap(record -> declarationRef(Optional.of(record)));
        }

        /** A constructor call; a type without its own constructor resolves to the type. */
        private Optional<ResolvedEdge> creationEdge(FileRun file, ObjectCreationExpr creation) {
            return callEdge(
                    file,
                    creation,
                    creation::resolve,
                    creation.getType().getNameAsString(),
                    creation.getArguments().size());
        }

        /**
         * Types used in declarations and bodies. Skipped: supertypes in extends/implements (their own relations),
         * the type of a {@code new} expression (a call), and the qualifier of a qualified type ({@code Map} in {@code
         * Map.Entry}).
         */
        private void references(FileRun file, CompilationUnit unit, List<ResolvedEdge> found) {
            for (ClassOrInterfaceType type : unit.findAll(ClassOrInterfaceType.class)) {
                Node parent = type.getParentNode().orElse(null);
                if (parent instanceof TypeDeclaration<?>
                        || (parent instanceof ObjectCreationExpr creation && sameNode(creation.getType(), type))
                        || (parent instanceof ClassOrInterfaceType outer
                                && outer.getScope()
                                        .filter(scope -> sameNode(scope, type))
                                        .isPresent())) {
                    continue;
                }
                Optional<String> sourceKey = SymbolKeys.enclosing(type);
                if (sourceKey.isPresent()) {
                    referenceEdge(file, new SymbolRef(file.path, sourceKey.orElseThrow()), type)
                            .ifPresent(found::add);
                }
            }
        }

        private Optional<ResolvedEdge> referenceEdge(FileRun file, SymbolRef source, ClassOrInterfaceType type) {
            if (file.withinBudget()) {
                Optional<ResolvedType> resolved = attempt(type::resolve);
                if (resolved.isPresent()) {
                    if (!resolved.orElseThrow().isReferenceType()) {
                        return Optional.empty(); // a type variable: no declaration to point at
                    }
                    Optional<ResolvedReferenceTypeDeclaration> declaration =
                            resolved.orElseThrow().asReferenceType().getTypeDeclaration();
                    if (declaration.isPresent()) {
                        return Optional.of(resolvedTypeEdge(
                                source, declaration.orElseThrow(), EdgeRelation.REFERENCES, line(type)));
                    }
                }
            }
            return Optional.of(typeNameMatched(source, type, EdgeRelation.REFERENCES));
        }

        private ResolvedEdge typeEdge(
                FileRun file, SymbolRef source, ClassOrInterfaceType supertype, EdgeRelation relation) {
            if (file.withinBudget()) {
                Optional<ResolvedType> resolved = attempt(supertype::resolve);
                if (resolved.isPresent() && resolved.orElseThrow().isReferenceType()) {
                    Optional<ResolvedReferenceTypeDeclaration> declaration =
                            resolved.orElseThrow().asReferenceType().getTypeDeclaration();
                    if (declaration.isPresent()) {
                        return resolvedTypeEdge(source, declaration.orElseThrow(), relation, line(supertype));
                    }
                }
            }
            return typeNameMatched(source, supertype, relation);
        }

        private ResolvedEdge resolvedTypeEdge(
                SymbolRef source, ResolvedReferenceTypeDeclaration declaration, EdgeRelation relation, int line) {
            return declarationRef(declaration.toAst())
                    .map(target -> edge(source, target, relation, line))
                    .orElseGet(() -> new ResolvedEdge(
                            source,
                            null,
                            declaration.getQualifiedName(),
                            relation,
                            EdgeProvenance.STATIC_RESOLVED,
                            line));
        }

        private ResolvedEdge typeNameMatched(SymbolRef source, ClassOrInterfaceType type, EdgeRelation relation) {
            List<SymbolRef> candidates = typesBySimpleName.getOrDefault(type.getNameAsString(), List.of());
            if (candidates.size() == 1) {
                return new ResolvedEdge(
                        source, candidates.getFirst(), null, relation, EdgeProvenance.STATIC_NAME_MATCH, line(type));
            }
            return new ResolvedEdge(
                    source, null, type.getNameWithScope(), relation, EdgeProvenance.STATIC_NAME_MATCH, line(type));
        }

        /** The target of a resolved call: the declaration, or its type when it has no source (implicit members). */
        private Optional<SymbolRef> methodTarget(ResolvedMethodLikeDeclaration method) {
            Optional<SymbolRef> declared = declarationRef(attempt(method::toAst).flatMap(node -> node));
            if (declared.isPresent()) {
                return declared;
            }
            return attempt(method::declaringType).flatMap(type -> declarationRef(type.toAst()));
        }

        /** A symbol of the revision for a declaration node from any parse under the root. */
        private Optional<SymbolRef> declarationRef(Optional<Node> node) {
            if (node.isEmpty()) {
                return Optional.empty();
            }
            Optional<Path> file = node.orElseThrow()
                    .findCompilationUnit()
                    .flatMap(CompilationUnit::getStorage)
                    .map(storage -> storage.getPath().toAbsolutePath().normalize())
                    .filter(path -> path.startsWith(root));
            Optional<String> key = SymbolKeys.enclosing(node.orElseThrow());
            if (file.isEmpty() || key.isEmpty()) {
                return Optional.empty();
            }
            String path = root.relativize(file.orElseThrow()).toString().replace('\\', '/');
            return Optional.of(new SymbolRef(path, key.orElseThrow()));
        }

        private ResolvedEdge nameMatched(SymbolRef source, List<SymbolRef> candidates, String targetRef, int line) {
            if (candidates.size() == 1) {
                counts.nameMatched++;
                return new ResolvedEdge(
                        source,
                        candidates.getFirst(),
                        null,
                        EdgeRelation.CALLS,
                        EdgeProvenance.STATIC_NAME_MATCH,
                        line);
            }
            counts.unresolved++;
            return new ResolvedEdge(
                    source, null, targetRef, EdgeRelation.CALLS, EdgeProvenance.STATIC_NAME_MATCH, line);
        }

        private ResolvedEdge edge(SymbolRef source, SymbolRef target, EdgeRelation relation, int line) {
            return new ResolvedEdge(source, target, null, relation, EdgeProvenance.STATIC_RESOLVED, line);
        }

        /**
         * {@code OVERRIDES} edges from each overridable method to the same signature in every revision supertype,
         * found through the {@code EXTENDS}/{@code IMPLEMENTS} edges with a target (M5 step 2). Signatures are the
         * parameter types as written, so an override of a generic parameter ({@code save(T)} by {@code save(Owner)})
         * isn't found. A method several types override is {@code HEURISTIC} for each of them: which one runs is
         * unknown (ADR-0004). Otherwise the edge is as strong as the weakest supertype edge on its path.
         */
        private void overrides() {
            Map<SymbolRef, List<Supertype>> supertypes = new HashMap<>();
            for (ResolvedEdge edge : edges.values()) {
                SymbolRef target = edge.target();
                if (target != null
                        && (edge.relation() == EdgeRelation.EXTENDS || edge.relation() == EdgeRelation.IMPLEMENTS)) {
                    supertypes
                            .computeIfAbsent(edge.source(), type -> new ArrayList<>())
                            .add(new Supertype(target, edge.provenance()));
                }
            }
            List<ResolvedEdge> found = new ArrayList<>();
            Map<SymbolRef, Integer> overriders = new HashMap<>();
            overridable.forEach((type, methods) -> ancestors(type, supertypes).forEach((ancestor, provenance) -> {
                Map<String, Declared> inherited = overridable.getOrDefault(ancestor, Map.of());
                methods.forEach((signature, method) -> {
                    Declared overridden = inherited.get(signature);
                    if (overridden != null) {
                        found.add(new ResolvedEdge(
                                method.ref(),
                                overridden.ref(),
                                null,
                                EdgeRelation.OVERRIDES,
                                provenance,
                                method.line()));
                        overriders.merge(overridden.ref(), 1, Integer::sum);
                    }
                });
            }));
            for (ResolvedEdge edge : found) {
                SymbolRef target = Objects.requireNonNull(edge.target(), "an override targets a method");
                merge(
                        overriders.getOrDefault(target, 0) > 1
                                ? new ResolvedEdge(
                                        edge.source(),
                                        target,
                                        null,
                                        edge.relation(),
                                        EdgeProvenance.HEURISTIC,
                                        edge.line())
                                : edge);
            }
        }

        /**
         * Every revision supertype of a type, transitively, with the weakest provenance on the strongest path to it.
         * The type itself is never its own ancestor, even in a cyclic hierarchy.
         */
        private Map<SymbolRef, EdgeProvenance> ancestors(SymbolRef type, Map<SymbolRef, List<Supertype>> supertypes) {
            Map<SymbolRef, EdgeProvenance> found = new LinkedHashMap<>();
            ArrayDeque<Supertype> pending = new ArrayDeque<>(supertypes.getOrDefault(type, List.of()));
            while (!pending.isEmpty()) {
                Supertype next = pending.removeFirst();
                EdgeProvenance known = found.get(next.type());
                if (next.type().equals(type) || (known != null && known.compareTo(next.provenance()) <= 0)) {
                    continue;
                }
                found.put(next.type(), next.provenance());
                for (Supertype above : supertypes.getOrDefault(next.type(), List.of())) {
                    pending.addLast(new Supertype(above.type(), weaker(next.provenance(), above.provenance())));
                }
            }
            return found;
        }

        /** Keeps one edge per relationship within a symbol: the first line, the strongest provenance. */
        private void merge(ResolvedEdge edge) {
            EdgeKey key = new EdgeKey(edge.source(), edge.target(), edge.targetRef(), edge.relation());
            edges.merge(
                    key,
                    edge,
                    (kept, added) -> new ResolvedEdge(
                            kept.source(),
                            kept.target(),
                            kept.targetRef(),
                            kept.relation(),
                            kept.provenance().compareTo(added.provenance()) <= 0
                                    ? kept.provenance()
                                    : added.provenance(),
                            Math.min(kept.line(), added.line())));
        }

        private static void add(Map<String, List<SymbolRef>> index, String key, SymbolRef ref) {
            index.computeIfAbsent(key, k -> new ArrayList<>()).add(ref);
        }
    }

    /** Resolution time of one file. */
    private final class FileRun {

        private final String path;
        private final Instant started;
        private boolean overBudget;

        FileRun(String path, Instant started) {
            this.path = path;
            this.started = started;
        }

        boolean withinBudget() {
            if (!overBudget && Duration.between(started, clock.instant()).compareTo(fileBudget) > 0) {
                overBudget = true;
            }
            return !overBudget;
        }
    }

    /**
     * Runs one solver call. The solver signals "can't" with many runtime exceptions (unsolved symbols, unsupported
     * constructs, its own bugs), and deep generic chains can overflow the stack; all of them mean "not resolved".
     */
    private static <T> Optional<T> attempt(Supplier<? extends T> resolution) {
        try {
            return Optional.of(resolution.get());
        } catch (RuntimeException | StackOverflowError ex) {
            return Optional.empty();
        }
    }

    private static String qualifiedSignature(ResolvedMethodLikeDeclaration method) {
        return attempt(method::getQualifiedSignature)
                .or(() -> attempt(() -> method.declaringType().getQualifiedName() + "." + method.getName()))
                .orElseGet(method::getName);
    }

    /**
     * Whether two children of one parent are the same node. {@code Node.equals} compares structure, so {@code a.Foo<a>}
     * would match its scope with its type argument; siblings never share a source range.
     */
    private static boolean sameNode(Node a, Node b) {
        return a.getRange().isPresent() && a.getRange().equals(b.getRange());
    }

    private static int line(Node node) {
        return node.getBegin().map(position -> position.line).orElse(1);
    }

    /** Provenance is ordered strongest first. */
    private static EdgeProvenance weaker(EdgeProvenance a, EdgeProvenance b) {
        return a.compareTo(b) >= 0 ? a : b;
    }

    /** A method a subtype can override, and the line of its name. */
    private record Declared(SymbolRef ref, int line) {}

    /** A direct supertype, as strong as the edge that names it. */
    private record Supertype(SymbolRef type, EdgeProvenance provenance) {}

    private record EdgeKey(
            SymbolRef source,
            @Nullable SymbolRef target,
            @Nullable String targetRef,
            EdgeRelation relation) {}

    /** Counters of one run. */
    private static final class Counts {

        private final int files;
        private int callSites;
        private int resolved;
        private int nameMatched;
        private int unresolved;
        private int external;
        private int filesOverBudget;
        private int filesFailed;

        Counts(int files) {
            this.files = files;
        }

        static EdgeStats failedAll(int files) {
            Counts counts = new Counts(files);
            counts.filesFailed = files;
            return counts.stats(0);
        }

        EdgeStats stats(int edges) {
            int inRepo = resolved + nameMatched + unresolved;
            double rate = inRepo == 0 ? 1.0 : (resolved + nameMatched) / (double) inRepo;
            return new EdgeStats(
                    files,
                    callSites,
                    resolved,
                    nameMatched,
                    unresolved,
                    external,
                    Math.round(rate * 10_000) / 10_000.0,
                    filesOverBudget,
                    filesFailed,
                    edges);
        }
    }
}
