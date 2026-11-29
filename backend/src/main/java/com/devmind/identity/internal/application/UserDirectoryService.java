package com.devmind.identity.internal.application;

import com.devmind.identity.UserDirectory;
import com.devmind.identity.UserId;
import com.devmind.identity.internal.persistence.AppUserRepository;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@link UserDirectory}: {@code app_user.email} is {@code citext}, so the lookup ignores case. */
@Service
class UserDirectoryService implements UserDirectory {

    private final AppUserRepository users;

    UserDirectoryService(AppUserRepository users) {
        this.users = users;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UserId> findByEmail(String email) {
        return users.findByEmail(email).map(user -> new UserId(user.publicId()));
    }
}
