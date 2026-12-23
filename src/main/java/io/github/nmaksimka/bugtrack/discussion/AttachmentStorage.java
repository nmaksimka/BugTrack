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
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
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
            "webp", "image/webp",
            "txt", "text/plain",
            "log", "text/plain",
            "pdf", "application/pdf",
            "zip", "application/zip");

    private final Path root;
    @Value("${bugtrack.storage-quota-enabled:false}")
    private boolean productionLimits;
    @Autowired
    private JdbcTemplate jdbc;
    @PersistenceContext
    private EntityManager entityManager;

    public String store(UploadedFile file, UUID userId, UUID bugId) {
        if (!productionLimits) return store(file);
        // Serialize quota checks across requests and instances, holding the lock until DB commit.
        jdbc.execute("select pg_advisory_xact_lock(284710216)");
        entityManager.flush();
        long total = jdbc.queryForObject("select coalesce(sum(size),0) from attachments", Long.class);
        long owned = jdbc.queryForObject("select coalesce(sum(a.size),0) from attachments a join memberships m on m.id=a.uploaded_by_id where m.user_id=?", Long.class, userId);
        long count = jdbc.queryForObject("select count(*) from attachments where bug_id=?", Long.class, bugId);
        if (total + file.size() > 800L * 1024 * 1024 || owned + file.size() > 50L * 1024 * 1024 || count >= MAX_FILES) {
            throw new DomainException("Лимит вложений исчерпан");
        }
        return store(file);
    }

    public AttachmentStorage(@Value("${bugtrack.storage-dir}") Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    public List<UploadedFile> accept(List<MultipartFile> files) {
        List<MultipartFile> present = files == null ? List.of()
                : files.stream().filter(file -> file != null && !file.isEmpty()).toList();
        if (present.size() > MAX_FILES) {
            throw new DomainException("За один раз можно прикрепить не больше " + MAX_FILES + " файлов");
        }
        List<UploadedFile> accepted = present.stream().map(AttachmentStorage::check).toList();
        if (productionLimits) {
            for (UploadedFile file : accepted) {
                if (file.size() > 5L * 1024 * 1024) throw new DomainException("Размер файла не должен превышать 5 МБ");
                if (!List.of("image/png", "image/jpeg", "image/webp", "application/pdf", "text/plain").contains(file.contentType()))
                    throw new DomainException("Разрешены PNG, JPEG, WebP, PDF, TXT и LOG");
            }
        }
        return accepted;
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

    public void deleteAfterCommit(String key) {
        Path path = resolve(key);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("Удаление вложения требует транзакцию");
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    org.slf4j.LoggerFactory.getLogger(AttachmentStorage.class)
                            .warn("Не удалось удалить файл вложения {}", key, e);
                }
            }
        });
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
