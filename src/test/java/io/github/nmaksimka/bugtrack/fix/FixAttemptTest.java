package io.github.nmaksimka.bugtrack.fix;

import io.github.nmaksimka.bugtrack.bug.*;
import io.github.nmaksimka.bugtrack.common.DomainException;
import io.github.nmaksimka.bugtrack.project.*;
import io.github.nmaksimka.bugtrack.user.User;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.*;

class FixAttemptTest {
    @Test
    void unassignedReviewCanBeClaimedOnlyOnce() {
        Project p = new Project("Demo", "QA", null, null, null);
        Membership dev = p.addMember(new User("Dev", "dev@example.test", "x"), Set.of(ProjectRole.DEVELOPER));
        Membership tester = p.addMember(new User("Tester", "tester@example.test", "x"), Set.of(ProjectRole.TESTER));
        Membership other = p.addMember(new User("Other", "other@example.test", "x"), Set.of(ProjectRole.TESTER));
        Bug bug = new Bug(p, tester, new BugDescription("Title", null, "Steps", "Expected", "Actual", "Environment"), Priority.HIGH, Severity.MAJOR);
        FixAttempt attempt = new FixAttempt(bug, 1, new FixDetails("Fix", List.of(), "Demo", "1.0", "Test", "Check"), dev, null);

        assertThat(attempt.getReviewer()).isNull();
        assertThatThrownBy(() -> attempt.claimReviewer(dev)).isInstanceOf(DomainException.class);
        attempt.claimReviewer(tester);
        assertThat(attempt.getReviewer()).isEqualTo(tester);
        assertThatThrownBy(() -> attempt.claimReviewer(other)).isInstanceOf(DomainException.class);
    }
}
