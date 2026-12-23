package io.github.nmaksimka.bugtrack.web;

import io.github.nmaksimka.bugtrack.IntegrationTest;
import io.github.nmaksimka.bugtrack.bug.BugRepository;
import io.github.nmaksimka.bugtrack.project.Project;
import io.github.nmaksimka.bugtrack.project.ProjectRepository;
import io.github.nmaksimka.bugtrack.security.CurrentUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
class BugPagesTest extends IntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    ProjectRepository projects;

    @Autowired
    BugRepository bugs;

    CurrentUser anna;
    CurrentUser sergey;
    Project portal;
    UUID loginBug;

    @BeforeEach
    void setUp() {
        anna = demoUser("anna");
        sergey = demoUser("sergey");
        portal = projects.findByKey("BT").orElseThrow();
        loginBug = bugs.findByProjectIdAndNumber(portal.getId(), 3).orElseThrow().getId();
    }

    @Test
    void listBoardAndFormRender() throws Exception {
        mvc.perform(get("/projects/{id}/bugs", portal.getId()).with(user(anna)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Ошибка входа")));
        mvc.perform(get("/projects/{id}/bugs", portal.getId()).param("status", "all").param("assignee", "me")
                        .param("q", "50%_").with(user(anna)))
                .andExpect(status().isOk());
        mvc.perform(get("/projects/{id}/board", portal.getId()).with(user(anna)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("На проверке")));
        mvc.perform(get("/projects/{id}/bugs/new", portal.getId()).with(user(anna)))
                .andExpect(status().isOk());
    }

    @Test
    void cardShowsTriageButtonOnlyToTeamLead() throws Exception {
        mvc.perform(get("/bugs/{id}", loginBug).with(user(sergey)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Провести триаж")));
        mvc.perform(get("/bugs/{id}", loginBug).with(user(anna)))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Провести триаж"))));
        mvc.perform(get("/bugs/{id}/triage", loginBug).with(user(sergey)))
                .andExpect(status().isOk());
        mvc.perform(get("/bugs/{id}/triage", loginBug).with(user(anna)))
                .andExpect(status().isForbidden());
    }

    @Test
    void createWithFileThenDownloadIt() throws Exception {
        MockMultipartFile file = new MockMultipartFile("files", "steps.txt", "text/plain", "шаги".getBytes());

        MvcResult created = mvc.perform(multipart("/projects/{id}/bugs", portal.getId()).file(file)
                        .param("title", "Не грузится аватар")
                        .param("steps", "Открыть профиль")
                        .param("expected", "Аватар виден")
                        .param("actual", "Серый квадрат")
                        .param("environment", "Firefox 132")
                        .param("priority", "LOW")
                        .param("severity", "MINOR")
                        .with(user(anna)).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        String location = createdBugLocation(created);

        String page = mvc.perform(get(location).with(user(anna)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Не грузится аватар")))
                .andReturn().getResponse().getContentAsString();
        String attachment = page.replaceAll("(?s).*href=\"(/attachments/[0-9a-f-]+)\".*", "$1");

        mvc.perform(get(attachment).with(user(anna)))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("attachment")))
                .andExpect(content().bytes("шаги".getBytes()));
    }

    @Test
    void createWithMultipleFilesDisplaysAndDownloadsEach() throws Exception {
        MockMultipartFile first = new MockMultipartFile("files", "first.png", "image/png", new byte[]{1, 2});
        MockMultipartFile second = new MockMultipartFile("files", "second.webp", "image/webp", new byte[]{3, 4});
        MvcResult created = mvc.perform(multipart("/projects/{id}/bugs", portal.getId()).file(first).file(second)
                        .param("title", "Several files")
                        .param("steps", "Open").param("expected", "OK").param("actual", "Error")
                        .param("environment", "Firefox").param("priority", "LOW").param("severity", "MINOR")
                        .with(user(anna)).with(csrf()))
                .andExpect(status().is3xxRedirection()).andReturn();
        String location = createdBugLocation(created);
        String page = mvc.perform(get(location).with(user(anna))).andExpect(status().isOk())
                .andExpect(content().string(containsString("first.png")))
                .andExpect(content().string(containsString("second.webp")))
                .andReturn().getResponse().getContentAsString();
        var matches = java.util.regex.Pattern.compile("href=\"(/attachments/[0-9a-f-]+)\"").matcher(page);
        var links = matches.results().map(m -> m.group(1)).distinct().toList();
        assertThat(links).hasSize(2);
        for (String link : links) {
            mvc.perform(get(link).with(user(anna))).andExpect(status().isOk());
        }
    }

    private String createdBugLocation(MvcResult created) throws Exception {
        String list = "/projects/" + portal.getId() + "/bugs";
        assertThat(created.getResponse().getRedirectedUrl()).isEqualTo(list);
        Object id = created.getFlashMap().get("createdBugId");
        assertThat(id).isInstanceOf(UUID.class);
        String location = "/bugs/" + id;
        mvc.perform(get(list).flashAttrs(created.getFlashMap()).with(user(anna)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(location)));
        return location;
    }

    @Test
    void invalidBugFormShowsErrors() throws Exception {
        mvc.perform(multipart("/projects/{id}/bugs", portal.getId())
                        .param("title", "")
                        .param("priority", "LOW")
                        .param("severity", "MINOR")
                        .with(user(anna)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Укажите заголовок")));
    }

    @Test
    void staleTriageShowsMessageInsteadOfOverwriting() throws Exception {
        mvc.perform(post("/bugs/{id}/triage", loginBug)
                        .param("version", "999")
                        .param("decision", "REJECTED")
                        .param("reason", "не баг")
                        .with(user(sergey)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("обновите страницу")));
    }

    @Test
    void notificationsOpenAndMarkRead() throws Exception {
        mvc.perform(get("/notifications").with(user(sergey)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Новый баг BT-3")));
        mvc.perform(post("/notifications/read-all").with(user(sergey)).with(csrf()))
                .andExpect(status().is3xxRedirection());
    }

    @Test
    void outsiderGetsForbiddenPage() throws Exception {
        mvc.perform(get("/bugs/{id}", loginBug).with(user(demoUser("admin"))))
                .andExpect(status().isForbidden());
    }
}
