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
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.slf4j.LoggerFactory;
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
    @Value("${bugtrack.supabase-url:}")
    private String supabaseUrl = "";
    @Value("${bugtrack.supabase-secret-key:}")
    private String supabaseKey = "";
    @Value("${bugtrack.supabase-bucket:bugtrack-attachments}")
    private String bucket = "bugtrack-attachments";
    @Autowired
    private JdbcTemplate jdbc;
    @PersistenceContext
    private EntityManager entityManager;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    private boolean remote() {
        return !supabaseUrl.isBlank();
    }

    public String store(UploadedFile file, UUID userId, UUID bugId) {
        if (!remote()) return store(file);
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

    private HttpRequest.Builder request(String path) {
        if (supabaseKey.isBlank()) throw new IllegalStateException("Supabase storage credentials are missing");
        return HttpRequest.newBuilder(URI.create(supabaseUrl + "/storage/v1/object/" + path))
                .header("apikey", supabaseKey)
                .timeout(Duration.ofSeconds(30));
    }

    private HttpResponse<byte[]> send(HttpRequest request) {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException e) {
            throw new UncheckedIOException("Storage request failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Storage request interrupted", e);
        }
    }

    private void remoteRollback(String key) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) return;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    try {
                        var response = send(request(bucket + "/" + key).DELETE().build());
                        if (response.statusCode() >= 300) throw new IllegalStateException("Storage delete failed");
                    } catch (RuntimeException e) {
                        LoggerFactory.getLogger(AttachmentStorage.class).warn("Failed to clean up rolled-back attachment {}", key);
                    }
                }
            }
        });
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
        if (remote()) {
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
        if (remote()) {
            remoteRollback(key);
            try {
                var response = send(request(bucket + "/" + key)
                        .header("Content-Type", file.contentType())
                        .POST(HttpRequest.BodyPublishers.ofByteArray(file.source().getBytes())).build());
                if (response.statusCode() < 200 || response.statusCode() >= 300)
                    throw new DomainException("Не удалось загрузить файл в хранилище");
                return key;
            } catch (IOException e) {
                throw new UncheckedIOException("Storage upload failed", e);
            }
        }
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
        if (remote()) {
            try { UUID.fromString(key); } catch (IllegalArgumentException e) {
                throw new NotFoundException("Файл не найден в хранилище");
            }
            var response = send(request("authenticated/" + bucket + "/" + key).GET().build());
            if (response.statusCode() == 404 || response.statusCode() == 400)
                throw new NotFoundException("Файл не найден в хранилище");
            if (response.statusCode() != 200) throw new DomainException("Не удалось получить файл");
            return new ByteArrayResource(response.body());
        }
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
