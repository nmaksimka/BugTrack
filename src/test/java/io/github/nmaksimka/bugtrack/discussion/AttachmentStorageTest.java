package io.github.nmaksimka.bugtrack.discussion;

import io.github.nmaksimka.bugtrack.common.DomainException;
import io.github.nmaksimka.bugtrack.common.NotFoundException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AttachmentStorageTest {

    @TempDir
    Path dir;

    @Test
    void contentTypeComesFromExtensionNotFromClient() {
        AttachmentStorage storage = new AttachmentStorage(dir);

        var accepted = storage.accept(List.of(file("Screen.PNG", "text/html", 10)));

        assertThat(accepted).singleElement().satisfies(f -> {
            assertThat(f.name()).isEqualTo("Screen.PNG");
            assertThat(f.contentType()).isEqualTo("image/png");
        });
    }

    @Test
    void pathInFileNameIsStripped() {
        AttachmentStorage storage = new AttachmentStorage(dir);

        var accepted = storage.accept(List.of(file("..\\..\\etc/passwd.txt", "text/plain", 10)));

        assertThat(accepted.getFirst().name()).isEqualTo("passwd.txt");
    }

    @Test
    void emptyInputsAreIgnored() {
        AttachmentStorage storage = new AttachmentStorage(dir);
        List<MultipartFile> files = new ArrayList<>();
        files.add(null);
        files.add(file("empty.txt", "text/plain", 0));

        assertThat(storage.accept(files)).isEmpty();
        assertThat(storage.accept(null)).isEmpty();
    }

    @Test
    void rejectsUnknownTypeTooBigFileAndTooManyFiles() {
        AttachmentStorage storage = new AttachmentStorage(dir);

        assertThatThrownBy(() -> storage.accept(List.of(file("page.html", "text/html", 10))))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> storage.accept(List.of(file("noext", "text/plain", 10))))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> storage.accept(List.of(
                file("big.zip", "application/zip", (int) AttachmentStorage.MAX_FILE_SIZE + 1))))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("10 МБ");
        List<MultipartFile> six = new ArrayList<>();
        for (int i = 0; i < AttachmentStorage.MAX_FILES + 1; i++) {
            six.add(file(i + ".txt", "text/plain", 1));
        }
        assertThatThrownBy(() -> storage.accept(six)).isInstanceOf(DomainException.class);
    }

    @Test
    void storedFileCanBeLoadedBack() throws IOException {
        AttachmentStorage storage = new AttachmentStorage(dir);
        var accepted = storage.accept(List.of(new MockMultipartFile("files", "log.txt", "text/plain", "hello".getBytes())));

        String key = storage.store(accepted.getFirst());

        assertThat(storage.load(key).getContentAsByteArray()).isEqualTo("hello".getBytes());
    }

    @Test
    void keyCannotEscapeStorageDirectory() {
        AttachmentStorage storage = new AttachmentStorage(dir.resolve("inner"));

        assertThatThrownBy(() -> storage.load("../secret.txt")).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> storage.load("missing")).isInstanceOf(NotFoundException.class);
    }

    private static MockMultipartFile file(String name, String type, int size) {
        return new MockMultipartFile("files", name, type, new byte[size]);
    }
}
