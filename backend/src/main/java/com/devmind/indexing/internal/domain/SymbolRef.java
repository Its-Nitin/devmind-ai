package com.devmind.indexing.internal.domain;

/**
 * A symbol of a revision by file and {@code symbol_key}, before it's mapped to a {@code code_symbol} ID. Keys are
 * unique within a file, but not within a revision (the same class can exist in two source sets).
 *
 * @param path repository-relative, '/'-separated
 */
public record SymbolRef(String path, String symbolKey) {}
