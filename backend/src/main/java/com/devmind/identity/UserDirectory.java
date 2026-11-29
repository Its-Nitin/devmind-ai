package com.devmind.identity;

import java.util.Optional;

/**
 * Looks users up by email, for operator tools that act as a configured user, such as the evaluation runner (M3).
 * Never back an endpoint with it: a lookup by email would let callers probe which accounts exist.
 */
public interface UserDirectory {

    /**
     * Returns the user with this email, compared case-insensitively.
     *
     * @return empty if there's no such user
     */
    Optional<UserId> findByEmail(String email);
}
