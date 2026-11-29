package com.devmind.evaluation.internal.report;

import static com.devmind.support.GitFixture.tree;
import static org.assertj.core.api.Assertions.assertThat;

import com.devmind.support.GitFixture;
import java.io.IOException;
import java.nio.file.Path;
import org.eclipse.jgit.lib.Constants;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DevMindCheckoutTest {

    @TempDir
    Path temp;

    @Test
    void readsHeadAndSeesTheWorkTreeDifferFromIt() throws IOException {
        // Given: a commit on main whose file was never checked out, so the work tree differs from HEAD
        String head;
        try (GitFixture repo = GitFixture.init(temp)) {
            head = repo.commit("main", tree().file("README.md", "# x\n")).name();
            repo.repository().updateRef(Constants.HEAD).link(Constants.R_HEADS + "main");
        }

        // When
        DevMindCheckout.State state = new DevMindCheckout().read(temp);

        // Then
        assertThat(state.commit()).isEqualTo(head);
        assertThat(state.dirty()).isTrue();
    }

    @Test
    void recordsUnknownOutsideACheckout() {
        // When
        DevMindCheckout.State state = new DevMindCheckout().read(temp);

        // Then
        assertThat(state).isEqualTo(new DevMindCheckout.State(DevMindCheckout.UNKNOWN, true));
    }
}
