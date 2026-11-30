package aegis.client;

import aegis.networklab.DiscoveryClient;
import aegis.networklab.MulticastConfig;
import aegis.networklab.MulticastHintSubscriber;
import aegis.networklab.MulticastSupport;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

import java.awt.Toolkit;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Random;

/**
 * AEGIS desktop device client — SIMULATION / TRAINING ONLY.
 *
 * <p>Thin JavaFX shell over {@link AlertClientEngine}: permanent SIMULATION banner,
 * connection status, durable-inbox alert table (survives restart), warning popup +
 * optional beep on fresh alerts, and a separate human "Acknowledge" gesture that
 * sends ACK_USER (never implied by ACK_RECEIVED).
 *
 * <p>Run: {@code mvn -pl aegis-client javafx:run} (plugin builds the module-path),
 * with flags e.g. {@code -Djavafx.args="--host localhost --port 9443 --device-id DEV-B01-F05-01
 * --truststore truststore.p12 --truststore-password changeit --inbox client-inbox.db --sound"}.
 */
public class ClientApp extends Application {

  /** Table row wrapper so ACK state updates without rebuilding the record. */
  private static final ButtonType ACKNOWLEDGE = new ButtonType("Acknowledge", ButtonBar.ButtonData.OK_DONE);
  private static final ButtonType LATER = new ButtonType("Later", ButtonBar.ButtonData.CANCEL_CLOSE);

  static final class AlertRow {
    final StringProperty alertId = new SimpleStringProperty();
    final StringProperty revision = new SimpleStringProperty();
    final StringProperty title = new SimpleStringProperty();
    final StringProperty priority = new SimpleStringProperty();
    final StringProperty category = new SimpleStringProperty();
    final StringProperty receivedAt = new SimpleStringProperty();
    final BooleanProperty userAcked = new SimpleBooleanProperty(false);
    final StringProperty simulation = new SimpleStringProperty("SIMULATION");

    AlertRow(AlertRecord a, boolean acked) {
      alertId.set(a.alertId());
      revision.set(Long.toString(a.revision()));
      title.set(a.title());
      priority.set(a.priority() == null ? "INFO" : a.priority());
      category.set(a.category() == null ? "—" : a.category());
      receivedAt.set(a.receivedAt() == null ? "" : a.receivedAt());
      userAcked.set(acked);
      simulation.set(a.simulation() ? "SIMULATION" : "SIMULATION?");
    }
  }

  private ClientConfig cfg;
  private InboxStore inbox;
  private AlertClientEngine engine;
  private final ObservableList<AlertRow> rows = FXCollections.observableArrayList();
  private Label statusLabel;
  private CheckBox soundBox;
  private TableView<AlertRow> table;
  private Label channelLabel;
  private MulticastWakeup wakeup;
  private MulticastHintSubscriber hintSubscriber;
  private String discoveryNote = "";

  @Override
  public void start(Stage stage) {
    List<String> raw = getParameters().getRaw();
    cfg = ClientConfig.fromArgs(raw.toArray(new String[0]));
    if (cfg.autoDiscover()) cfg = discover(cfg);
    System.out.println("AEGIS client (SIMULATION/TRAINING) device=" + cfg.deviceId()
        + " target=" + cfg.host() + ":" + cfg.port() + " inbox=" + cfg.inboxDb());
    inbox = new InboxStore(cfg.inboxDb(), cfg.deviceId());
    engine = new AlertClientEngine(cfg, inbox,
        (host, port) -> TlsSupport.clientContext(cfg.truststore(), cfg.truststorePassword())
            .getSocketFactory().createSocket(host, port),
        Thread::sleep, Clock.systemUTC(), new Random(), new EngineListener());

    // Permanent simulation banner — this system must never be mistaken for a real EBS.
    Label banner = new Label("⚠ SIMULATION / TRAINING ONLY — NOT A REAL EMERGENCY BROADCAST SYSTEM ⚠");
    banner.setStyle("-fx-background-color:#b71c1c;-fx-text-fill:white;-fx-font-weight:bold;-fx-padding:8 12 8 12;");
    banner.setMaxWidth(Double.MAX_VALUE);

    statusLabel = new Label("State: NEW — " + cfg.deviceId() + " → " + cfg.host() + ":" + cfg.port());
    statusLabel.setStyle("-fx-padding:6 12 6 12;-fx-font-size:13;");
    channelLabel = new Label();
    channelLabel.setStyle("-fx-padding:0 12 6 12;-fx-font-size:12;-fx-text-fill:#455a64;");
    channelLabel.setWrapText(true);
    startMulticastWakeup();

    table = new TableView<>(rows);
    table.getSelectionModel().setSelectionMode(SelectionMode.SINGLE);
    table.setPlaceholder(new Label("No active alerts. Durable inbox: " + cfg.inboxDb()));
    table.getColumns().setAll(List.of(
        col("Alert", 140, r -> r.alertId),
        col("Rev", 50, r -> r.revision),
        col("Priority", 90, r -> r.priority),
        col("Category", 90, r -> r.category),
        col("Title", 320, r -> r.title),
        col("Received (UTC)", 180, r -> r.receivedAt),
        col("Label", 100, r -> r.simulation),
        ackCol()));
    VBox.setVgrow(table, Priority.ALWAYS);

    Button ackButton = new Button("Acknowledge (user gesture → ACK_USER)");
    ackButton.setOnAction(ev -> {
      AlertRow row = table.getSelectionModel().getSelectedItem();
      if (row == null) return;
      boolean ok = engine.ackUser(row.alertId.get(), cfg.userId());
      if (ok) row.userAcked.set(true);
      else table.refresh();
    });
    Button syncButton = new Button("Sync now");
    syncButton.setOnAction(ev -> engine.requestSync());
    soundBox = new CheckBox("Alert sound");
    soundBox.setSelected(cfg.soundEnabled());
    Region spacer = new Region();
    HBox.setHgrow(spacer, Priority.ALWAYS);
    HBox buttons = new HBox(10, ackButton, syncButton, spacer, soundBox);
    buttons.setPadding(new Insets(8, 12, 8, 12));

    VBox center = new VBox(table);
    BorderPane root = new BorderPane();
    VBox top = new VBox(banner, statusLabel, channelLabel);
    root.setTop(top);
    root.setCenter(center);
    root.setBottom(buttons);

    // Durable redisplay: whatever was committed in a previous session shows up immediately.
    reloadFromInbox();

    stage.setTitle("AEGIS Device Client — SIMULATION — " + cfg.deviceId());
    stage.setScene(new Scene(root, 1024, 640));
    stage.setOnCloseRequest(ev -> shutdown());
    stage.show();

    engine.start();
  }

  @Override
  public void stop() {
    shutdown();
  }

  private void shutdown() {
    if (hintSubscriber != null) hintSubscriber.close();
    if (engine != null) engine.close();
    if (inbox != null) inbox.close();
  }

  /** Bài 7: broadcast DISCOVER_EBS; the reply is untrusted until the pinned TLS handshake succeeds. */
  private ClientConfig discover(ClientConfig c) {
    try {
      DiscoveryClient.UntrustedEndpoint ep = new DiscoveryClient(
          new DiscoveryClient.Config("255.255.255.255", c.discoveryPort(), 2000, null)).discoverUntrusted();
      discoveryNote = " (found by UDP discovery: " + ep.serverId() + ")";
      System.out.println("[client] discovered " + ep.serverId() + " at " + ep.serverHost() + ":" + ep.tlsPort());
      return c.withEndpoint(ep.serverHost(), ep.tlsPort());
    } catch (Exception e) {
      discoveryNote = " (UDP discovery failed, using localhost: " + e.getMessage() + ")";
      System.out.println("[client] discovery failed: " + e.getMessage());
      return c.withEndpoint("localhost", c.port());
    }
  }

  /** Bài 8: join the hint group; each hint for an unseen revision triggers a TLS SYNC. */
  private void startMulticastWakeup() {
    if (!cfg.multicastEnabled()) {
      channelLabel.setText("Fast channel: multicast off — alerts arrive by TLS push" + discoveryNote);
      return;
    }
    String where = cfg.multicastGroup() + ":" + cfg.multicastPort();
    wakeup = new MulticastWakeup(inbox::knownRevisions, () -> engine.requestSync(),
        hint -> Platform.runLater(() -> channelLabel.setText("Fast channel: multicast " + where
            + " — signed hints " + wakeup.hintsReceived() + " (forged dropped " + wakeup.hintsRejected()
            + "), SYNC woken " + wakeup.syncsTriggered()
            + " — last " + hint.alertId() + " rev " + hint.revision() + " at "
            + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")) + discoveryNote)),
        () -> engine.hintPublicKey(), System::currentTimeMillis);
    try {
      String nif = cfg.multicastInterface() != null ? cfg.multicastInterface()
          : MulticastSupport.interfaceToward(cfg.host()); // join on the LAN the server is on
      hintSubscriber = new MulticastHintSubscriber(new MulticastConfig(cfg.multicastGroup(),
          cfg.multicastPort(), 1, nif, true), wakeup);
      channelLabel.setText("Fast channel: multicast " + where + " joined — waiting for hints" + discoveryNote);
    } catch (Exception e) {
      channelLabel.setText("Fast channel: multicast unavailable (" + e.getMessage()
          + ") — TLS push still delivers" + discoveryNote);
    }
  }

  private void reloadFromInbox() {
    rows.clear();
    // L2: keep the durable user-ack state — an alert already acknowledged in a previous
    // session (or before reconnect) must not show up as un-acked again.
    for (InboxStore.ActiveAlert a : inbox.activeAlertsWithAck()) {
      rows.add(new AlertRow(a.alert(), a.userAcked()));
    }
  }

  private static TableColumn<AlertRow, String> col(String name, double width,
                                                   java.util.function.Function<AlertRow, StringProperty> f) {
    TableColumn<AlertRow, String> c = new TableColumn<>(name);
    c.setPrefWidth(width);
    c.setCellValueFactory(data -> f.apply(data.getValue()));
    return c;
  }

  private static TableColumn<AlertRow, Boolean> ackCol() {
    TableColumn<AlertRow, Boolean> c = new TableColumn<>("User ACK");
    c.setPrefWidth(90);
    c.setCellValueFactory(data -> data.getValue().userAcked);
    return c;
  }

  /** Engine callbacks arrive on background threads — marshal everything to FX. */
  private final class EngineListener implements ClientListener {
    @Override
    public void onState(AlertClientEngine.State oldState, AlertClientEngine.State newState) {
      System.out.println("[client] state " + oldState + " -> " + newState);
      Platform.runLater(() -> {
        statusLabel.setText("State: " + newState + " — " + cfg.deviceId() + " → " + cfg.host() + ":" + cfg.port());
        statusLabel.setStyle("-fx-padding:6 12 6 12;-fx-font-size:13;-fx-text-fill:"
            + switch (newState) {
              case ONLINE -> "#1b5e20";
              case RECONNECTING, CONNECTING -> "#e65100";
              case FAILED, STOPPED -> "#b71c1c";
              default -> "#37474f";
            } + ";");
        if (newState == AlertClientEngine.State.ONLINE) reloadFromInbox();
      });
    }

    @Override
    public void onAlert(AlertRecord alert, boolean fresh) {
      if (!fresh) return; // duplicates/stale never redisplay
      Platform.runLater(() -> {
        rows.removeIf(r -> r.alertId.get().equals(alert.alertId()));
        AlertRow row = new AlertRow(alert, false);
        rows.add(0, row);
        if (soundBox.isSelected()) {
          try { Toolkit.getDefaultToolkit().beep(); } catch (Throwable ignored) { }
        }
        Alert popup = new Alert(Alert.AlertType.WARNING,
            (alert.instruction() == null ? "" : alert.instruction() + "\n\n")
                + "Alert: " + alert.alertId() + " rev " + alert.revision()
                + " | Priority: " + alert.priority() + " | Category: " + alert.category()
                + "\nExpires: " + (alert.expiresAt() == null ? "—" : alert.expiresAt())
                + "\n\nThis is a SIMULATION. Acknowledge records a human acknowledgement (ACK_USER).",
            ACKNOWLEDGE, LATER);
        popup.setTitle("SIMULATION — Emergency Alert");
        popup.setHeaderText("⚠ SIMULATION / TRAINING — " + alert.title());
        // Same human gesture as the main-window button; "Later" leaves it unacknowledged.
        popup.resultProperty().addListener((obs, was, choice) -> {
          if (choice == ACKNOWLEDGE && engine.ackUser(alert.alertId(), cfg.userId())) row.userAcked.set(true);
        });
        popup.show();
      });
    }

    @Override
    public void onCancel(String alertId, long revision, String reason) {
      Platform.runLater(() -> rows.removeIf(r -> r.alertId.get().equals(alertId)));
    }

    @Override
    public void onError(String context, Throwable error) {
      Platform.runLater(() -> statusLabel.setText("State: " + engine.state() + " — " + context
          + (error == null || error.getMessage() == null ? "" : ": " + error.getMessage())));
    }
  }

  public static void main(String[] args) {
    launch(args);
  }
}
