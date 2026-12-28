package aegis.protocol;
public enum MessageType {
  HELLO, SERVER_HELLO, AUTH_OPERATOR, AUTH_DEVICE, AUTH_RESULT, LOGOUT, ERROR,
  INCIDENT_CREATE, INCIDENT_TRANSITION, ALERT_CREATE, ALERT_PUBLISH, ALERT_UPDATE, ALERT_CANCEL, COMMAND_RESULT,
  ALERT_PUSH, ACK_RECEIVED, ACK_USER, CANCEL_PUSH, ACK_CANCEL, SYNC_REQUEST, SYNC_RESULT, HEARTBEAT, HEARTBEAT_ACK,
  STATUS_SUBSCRIBE, STATUS_SNAPSHOT, STATUS_DELTA, INCIDENT_EVENT, METRIC_SAMPLE,
  ADMIN_GRANT_APPROVE, ADMIN_GRANT_REVOKE,
  /** Device-originated SOS report (button held 3 s). Additive, still EBSP/2.0. */
  DEVICE_SOS,
  /** Operator asks which devices have confirmed one alert. Additive, still EBSP/2.0. */
  ALERT_STATUS,
  /** Operator reads SOP alert templates and realistic zone labels. Additive, still EBSP/2.0. */
  TEMPLATE_LIST,
  /** SYSTEM_ADMIN reads overview/users/grants/devices/audit over TLS. Additive, still EBSP/2.0. */
  ADMIN_QUERY,
  /** SYSTEM_ADMIN enrolls a new device with a one-time Argon2id secret. Additive, still EBSP/2.0. */
  ADMIN_DEVICE_ENROLL,
  /** SYSTEM_ADMIN enables or disables a device immediately. Additive, still EBSP/2.0. */
  ADMIN_DEVICE_TOGGLE,
  /** SYSTEM_ADMIN enables or disables an operator account immediately. Additive, still EBSP/2.0. */
  ADMIN_USER_TOGGLE,
  /** Lists SOS and Facility Reports (scoped for Operator/Admin, own reports for Device). Additive, still EBSP/2.0. */
  REPORT_LIST,
  /** Operator/Admin updates status of a field report (OPEN->ACKNOWLEDGED->IN_PROGRESS->RESOLVED/ESCALATED). Additive, still EBSP/2.0. */
  REPORT_STATUS_UPDATE,
  /** Server pushes live status updates of a field report back to the submitting Device. Additive, still EBSP/2.0. */
  REPORT_UPDATE
}
