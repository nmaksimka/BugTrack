package io.github.nmaksimka.bugtrack;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.nmaksimka.bugtrack.bug.BugFilter;
import io.github.nmaksimka.bugtrack.bug.BugRow;
import io.github.nmaksimka.bugtrack.bug.BugService;
import io.github.nmaksimka.bugtrack.bug.BugStatus;
import io.github.nmaksimka.bugtrack.project.ProjectRepository;
import io.github.nmaksimka.bugtrack.project.ProjectService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class BugtrackApplicationTests extends IntegrationTest {

    @Autowired
    ProjectService projectService;

    @Autowired
    ProjectRepository projects;

    @Autowired
    BugService bugService;

    @Autowired
    ObjectMapper objectMapper;

    @Test
    void demoDataMatchesSchemaAndIsVisibleToMembers() {
        var list = projectService.listForUser(demoUser("anna").id());

        assertThat(list).extracting(ProjectService.ProjectSummary::key).containsExactly("FX", "BT", "MA");
        assertThat(list).filteredOn(p -> p.key().equals("BT"))
                .singleElement()
                .satisfies(p -> assertThat(p.openBugs()).isEqualTo(5));
    }

    @Test
    void bugzillaSampleIsImportedWithMappedStatuses() {
        var sample = BugzillaSample.read(objectMapper);
        var firefox = projects.findByKey("FX").orElseThrow();
        var all = new BugFilter("", Set.of(), null, null);

        var page = bugService.list(demoUser("anna").id(), firefox.getId(), all, 0);

        assertThat(page.getTotalElements()).isEqualTo(sample.size());
        long unconfirmed = sample.stream().filter(e -> e.status().equals("UNCONFIRMED")).count();
        long newOnes = bugService.list(demoUser("anna").id(), firefox.getId(),
                new BugFilter("", Set.of(BugStatus.NEW), null, null), 0).getTotalElements();
        assertThat(newOnes).isEqualTo(unconfirmed);
        assertThat(page.getContent()).extracting(BugRow::status)
                .contains(BugStatus.NEW, BugStatus.ASSIGNED, BugStatus.IN_PROGRESS, BugStatus.DUPLICATE, BugStatus.REJECTED);
    }
}
