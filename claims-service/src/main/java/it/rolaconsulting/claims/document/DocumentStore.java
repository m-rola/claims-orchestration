package it.rolaconsulting.claims.document;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Uploaded claim documents on the local file system: the content in {@code <id>} and its metadata in
 * {@code <id>.properties}.
 *
 * <p>Deliberately simple. Camunda 8 has its own document handling, but without a configured store it
 * keeps documents in memory only; a real system would use S3-compatible storage (see the spec).
 */
@Component
public class DocumentStore {

    public static final Set<String> ACCEPTED_TYPES = Set.of("application/pdf", "image/png", "image/jpeg");

    private final Path directory;

    public DocumentStore(@Value("${claims.documents.directory}") Path directory) throws IOException {
        this.directory = Files.createDirectories(directory);
    }

    public StoredDocument save(String filename, String contentType, byte[] content) {
        if (!ACCEPTED_TYPES.contains(contentType)) {
            throw new IllegalArgumentException("Unsupported document type " + contentType);
        }
        var document = new StoredDocument(UUID.randomUUID().toString(), filename, contentType, content.length,
                sha256(content));
        var metadata = new Properties();
        metadata.setProperty("filename", filename == null ? "" : filename);
        metadata.setProperty("contentType", contentType);
        metadata.setProperty("sha256", document.sha256());
        try {
            Files.write(directory.resolve(document.id()), content);
            try (var out = Files.newBufferedWriter(directory.resolve(document.id() + ".properties"))) {
                metadata.store(out, null);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return document;
    }

    public Optional<StoredDocument> find(String id) {
        try {
            String key = UUID.fromString(id).toString();
            Path metadataFile = directory.resolve(key + ".properties");
            if (!Files.exists(metadataFile)) {
                return Optional.empty();
            }
            var metadata = new Properties();
            try (var in = Files.newBufferedReader(metadataFile)) {
                metadata.load(in);
            }
            return Optional.of(new StoredDocument(key, metadata.getProperty("filename"),
                    metadata.getProperty("contentType"), Files.size(directory.resolve(key)),
                    metadata.getProperty("sha256")));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public byte[] content(String id) {
        try {
            return Files.readAllBytes(directory.resolve(UUID.fromString(id).toString()));
        } catch (IOException e) {
            throw new UncheckedIOException("Document " + id + " cannot be read", e);
        }
    }

    public static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
