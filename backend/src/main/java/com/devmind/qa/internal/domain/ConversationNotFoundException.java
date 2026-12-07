package com.devmind.qa.internal.domain;

import com.devmind.shared.NotFoundException;
import java.io.Serial;

/**
 * The conversation doesn't exist, belongs to another user, or belongs to another project; deliberately
 * indistinguishable (API-8).
 */
public class ConversationNotFoundException extends NotFoundException {

    @Serial
    private static final long serialVersionUID = 1L;

    public ConversationNotFoundException() {
        super("conversation-not-found", "Conversation not found.");
    }
}
