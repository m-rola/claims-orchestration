package it.rolaconsulting.claims.document;

/**
 * Reference to an uploaded document, stored as a process variable. The content stays in the
 * {@link DocumentStore}; the process only carries this reference.
 */
public record StoredDocument(String id, String filename, String contentType, long size, String sha256) {
}
