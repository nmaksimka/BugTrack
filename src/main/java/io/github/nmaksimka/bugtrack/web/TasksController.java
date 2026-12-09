package io.github.nmaksimka.bugtrack.web;

import io.github.nmaksimka.bugtrack.bug.TaskService;
import io.github.nmaksimka.bugtrack.project.ProjectService;
import io.github.nmaksimka.bugtrack.security.CurrentUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.UUID;

@Controller
public class TasksController {
    private final TaskService taskService;
    private final ProjectService projectService;

    public TasksController(TaskService taskService, ProjectService projectService) {
        this.taskService = taskService;
        this.projectService = projectService;
    }

    @GetMapping("/projects/{projectId}/tasks")
    public String tasks(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID projectId,
                        @RequestParam(defaultValue = "assigned") String tab, Model model) {
        TaskService.MyTasks tasks = taskService.myTasks(user.id(), projectId);
        boolean review = tab.equals("review");
        model.addAttribute("project", projectService.ref(user.id(), projectId));
        model.addAttribute("tasks", tasks);
        model.addAttribute("tab", review ? "review" : "assigned");
        model.addAttribute("rows", review ? tasks.toReview() : tasks.assigned());
        return "bugs/tasks";
    }
}
