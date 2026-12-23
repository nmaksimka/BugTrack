package io.github.nmaksimka.bugtrack.release;

import io.github.nmaksimka.bugtrack.bug.*;
import io.github.nmaksimka.bugtrack.common.DomainException;
import io.github.nmaksimka.bugtrack.project.*;
import io.github.nmaksimka.bugtrack.user.User;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.*;

class ReleaseTest {
    @Test
    void onlyIncludedBlockingOpenBugsPreventRelease() {
        Project project = new Project("Demo", "QA", null, null, null);
        Membership tester = project.addMember(new User("Tester", "tester@example.test", "x"), Set.of(ProjectRole.TESTER));
        Bug bug = new Bug(project, tester, new BugDescription("Title", null, "Steps", "Expected", "Actual", "Environment"), Priority.HIGH, Severity.MAJOR);
        Release release = new Release(project, "1.0", null, null);
        ReleaseItem item = release.addBug(bug, false);

        assertThat(release.isReady()).isTrue();
        item.changeBlocksRelease(true);
        assertThat(release.isReady()).isFalse();
        assertThatThrownBy(release::release).isInstanceOf(DomainException.class);
        item.changeBlocksRelease(false);
        release.release();
        assertThat(release.getStatus()).isEqualTo(ReleaseStatus.RELEASED);
        assertThatThrownBy(() -> item.changeBlocksRelease(true)).isInstanceOf(DomainException.class);
    }
}
