package com.devmind.retrieval.internal.application;

import java.util.Objects;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Short read-only transactions for retrieval reads. Programmatic, because a retriever runs on its own virtual thread
 * and must embed its query before the transaction opens (SPRING-2), and because the {@code set_config(..., true)}
 * settings it makes last only until the transaction ends.
 */
@Component
class ReadTransactions {

    private final TransactionTemplate template;

    ReadTransactions(PlatformTransactionManager transactionManager) {
        this.template = new TransactionTemplate(transactionManager);
        this.template.setReadOnly(true);
    }

    /** Runs {@code work} in a new read-only transaction and returns its non-null result. */
    <T> T read(Supplier<T> work) {
        return Objects.requireNonNull(template.execute(status -> work.get()));
    }
}
