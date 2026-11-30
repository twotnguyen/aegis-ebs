package aegis.networklab;

/**
 * Authoritative alert content as served over TLS (the ONLY displayable source).
 * Serializable only for the Bài 6 {@link AlertArchive} exchange; records deserialize through
 * their canonical constructor, so no hidden field state can be injected.
 */
public record AlertContent(String alertId, long revision, String title, String body,
                           String priority, String issuedAt) implements java.io.Serializable {}
