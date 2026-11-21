package io.github.nmaksimka.bugtrack.discussion;

import io.github.nmaksimka.bugtrack.common.DomainException;
import io.github.nmaksimka.bugtrack.common.NotFoundException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.PathResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Component
public class AttachmentStorage {

    static final long MAX_FILE_SIZE = 10L * 1024 * 1024;
    static final int MAX_FILES = 5;
    static final Map<String, String> CONTENT_TYPES = Map.of(
            "png", "image/png",
            "jpg", "image/jpeg",
            "jpeg", "image/jpeg",
            "gif", "image/gif",
            "txt", "text/plain",
            "log", "text/plain",
            "pdf", "application/pdf",
            "zip", "application/zip");

    private final Path root;

    public AttachmentStorage(@Value("${bugtrack.storage-dir}") Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    public List<UploadedFile> accept(List<MultipartFile> files) {
        List<MultipartFile> present = files == null ? List.of()
                : files.stream().filter(file -> file != null && !file.isEmpty()).toList();
        if (present.size() > MAX_FILES) {
            throw new DomainException("За один раз можно прикрепить не больше " + MAX_FILES + " файлов");
        }
        return present.stream().map(AttachmentStorage::check).toList();
    }

    public String store(UploadedFile file) {
        String key = UUID.randomUUID().toString();
        Path target = resolve(key);
        try (InputStream in = file.source().getInputStream()) {
            Files.createDirectories(root);
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException("Не удалось сохранить файл " + file.name(), e);
        }
        deleteIfRolledBack(target);
        return key;
    }

    public Resource load(String key) {
        Path path = resolve(key);
        if (!Files.isReadable(path)) {
            throw new NotFoundException("Файл не найден в хранилище");
        }
        return new PathResource(path);
    }

    private Path resolve(String key) {
        Path path = root.resolve(key).normalize();
        if (!path.getParent().equals(root)) {
            throw new NotFoundException("Файл не найден в хранилище");
        }
        return path;
    }

    private static UploadedFile check(MultipartFile file) {
        String name = cleanName(file.getOriginalFilename());
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new DomainException("Файл «" + name + "» больше 10 МБ");
        }
        String extension = StringUtils.getFilenameExtension(name);
        String contentType = extension == null ? null : CONTENT_TYPES.get(extension.toLowerCase(Locale.ROOT));
        if (contentType == null) {
            throw new DomainException("Файл «" + name + "»: разрешены png, jpg, gif, txt, log, pdf, zip");
        }
        return new UploadedFile(file, name, contentType, file.getSize());
    }

    private static String cleanName(String original) {
        String name = StringUtils.getFilename(original == null ? "" : original.replace('\\', '/'));
        name = name == null ? "" : name.replaceAll("[\\p{Cntrl}\"]", "").strip();
        if (name.isEmpty()) {
            return "file";
        }
        return name.length() > 255 ? name.substring(name.length() - 255) : name;
    }

    private static void deleteIfRolledBack(Path path) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    try {
                        Files.deleteIfExists(path);
                    } catch (IOException ignored) {
                    }
                }
            }
        });
    }

    public record UploadedFile(MultipartFile source, String name, String contentType, long size) {
    }
}
