package aegis.server;

/**
 * High-Availability node role for Active-Standby 2-node edge deployment.
 * <ul>
 *   <li>{@link #STANDALONE} — default single-node server (HA disabled).</li>
 *   <li>{@link #PRIMARY} — active node streaming SQLite snapshots &amp; heartbeats to Standby.</li>
 *   <li>{@link #STANDBY} — passive node receiving snapshots; gateway/discovery/multicast stay OFF until promotion.</li>
 *   <li>{@link #PROMOTED} — former standby that took over active service after primary loss.</li>
 * </ul>
 */
public enum HaRole {
  STANDALONE,
  PRIMARY,
  STANDBY,
  PROMOTED
}
