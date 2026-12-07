package com.devmind.support;

import com.devmind.identity.UserId;
import com.devmind.project.ProjectId;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Inserts users and projects straight into the database, for tests below the web layer. Every call creates new rows
 * with unique values, because the test database isn't cleaned between tests.
 */
public final class TestProjects {

    /** A project and its owner; {@code id} is the internal {@code project.id}, {@code publicId} the API one. */
    public record OwnedProject(UserId owner, long id, ProjectId publicId) {}

    private final JdbcClient jdbc;

    public TestProjects(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public UserId insertUser() {
        UUID publicId = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO app_user (public_id, email, display_name, password_hash, created_at)
                        VALUES (?, ?, 'Test User', 'not-a-hash', now())
                        """).params(publicId, "user-" + publicId + "@test.local").update();
        return new UserId(publicId);
    }

    public OwnedProject insertProject() {
        return insertProject(insertUser());
    }

    /** A project of an existing user, e.g. one signed in through {@link TestUsers}. */
    public OwnedProject insertProject(UserId owner) {
        UUID publicId = UUID.randomUUID();
        long id = jdbc.sql("""
                        INSERT INTO project (public_id, owner_id, name, source_type, source_location, created_at)
                        VALUES (?, ?, ?, 'LOCAL', '/targets/p', now())
                        RETURNING id
                        """)
                .params(publicId, owner.value(), "p-" + publicId)
                .query(Long.class)
                .single();
        return new OwnedProject(owner, id, new ProjectId(publicId));
    }
}
