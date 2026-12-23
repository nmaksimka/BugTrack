package io.github.nmaksimka.bugtrack.web;

import io.github.nmaksimka.bugtrack.common.DomainException;
import io.github.nmaksimka.bugtrack.common.ForbiddenException;
import io.github.nmaksimka.bugtrack.common.NotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;

@ControllerAdvice
public class ErrorHandler {

    @ExceptionHandler(ForbiddenException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public String forbidden(ForbiddenException e, Model model) {
        return message(model, "Нет доступа", e.getMessage());
    }

    @ExceptionHandler(NotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public String notFound(NotFoundException e, Model model) {
        return message(model, "Не найдено", e.getMessage());
    }

    @ExceptionHandler(DomainException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public String domain(DomainException e, Model model) {
        return message(model, "Действие недоступно", e.getMessage());
    }

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public String stale(Model model) {
        return message(model, "Карточка изменилась",
                "Пока вы работали, баг изменил кто-то другой. Вернитесь назад, обновите страницу и повторите действие.");
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    @ResponseStatus(HttpStatus.PAYLOAD_TOO_LARGE)
    public String tooLarge(Model model) {
        return message(model, "Файлы слишком большие", "Проверьте размер каждого файла и общий размер вложений.");
    }

    @ExceptionHandler(MultipartException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public String invalidUpload(Model model) {
        return message(model, "Не удалось загрузить вложения", "Файлы не сохранены. Вернитесь к форме и выберите их повторно.");
    }

    private static String message(Model model, String title, String message) {
        model.addAttribute("title", title);
        model.addAttribute("message", message);
        return "error/message";
    }
}
