package aegis.client;

import aegis.networklab.DiscoveryClient;
import aegis.networklab.DiscoveryRejectedException;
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
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.Labeled;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;

import javax.net.ssl.SSLContext;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.SourceDataLine;
import java.io.IOException;
import java.time.Clock;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * AEGIS desktop workstation client — SIMULATION / TRAINING ONLY.
 *
 * <p>Thin JavaFX shell over {@link AlertClientEngine}:
 * <ul>
 *   <li>Priority color-coded Hero Alert Card with readable evacuation/action instructions
 *       and prominent human Acknowledge gesture ({@code ACK_USER});</li>
 *   <li>Realistic room/floor location from {@code AUTH_RESULT};</li>
 *   <li>Auto-closing popups when an alert is cancelled or expires;</li>
 *   <li>Two-way safety: employee SOS button sending {@code DEVICE_SOS} with incident note
 *       (same wire contract as the physical ESP32 Zone Beacon);</li>
 *   <li>Durable SQLite inbox surviving restart + signed multicast fast-channel telemetry.</li>
 * </ul>
 */
public class ClientApp extends Application {

  static final ButtonType ACKNOWLEDGE_BUTTON = new ButtonType("Xác nhận an toàn (ACK_USER)", ButtonBar.ButtonData.OK_DONE);
  static final ButtonType LATER_BUTTON = new ButtonType("Để sau", ButtonBar.ButtonData.CANCEL_CLOSE);
  private static final ButtonType ACKNOWLEDGE = ACKNOWLEDGE_BUTTON;
  private static final ButtonType LATER = LATER_BUTTON;
  private static final float CHIME_SAMPLE_RATE = 16_000f;

  /** Headless-testable button/checkbox literal-text configuration (mnemonic parsing disabled). */
  record ControlSpec(String text, boolean mnemonicParsing) {
    String renderedText() {
      if (!mnemonicParsing || text == null) return text;
      int idx = text.indexOf('_');
      return idx < 0 ? text : text.substring(0, idx) + text.substring(idx + 1);
    }
  }

  static ControlSpec literalControlSpec(String text) {
    return new ControlSpec(text, false);
  }

  static Button noMnemonicButton(String text) {
    ControlSpec spec = literalControlSpec(text);
    Button b = new Button(spec.text());
    b.setMnemonicParsing(spec.mnemonicParsing());
    return b;
  }

  static CheckBox noMnemonicCheckBox(String text) {
    ControlSpec spec = literalControlSpec(text);
    CheckBox cb = new CheckBox(spec.text());
    cb.setMnemonicParsing(spec.mnemonicParsing());
    return cb;
  }

  static void disableMnemonicParsing(DialogPane pane, ButtonType... types) {
    if (pane == null) return;
    for (ButtonType bt : types) {
      Node node = pane.lookupButton(bt);
      if (node instanceof Labeled labeled) {
        labeled.setMnemonicParsing(false);
      }
    }
  }

  /** Monotonic generation gate ensuring stale async inbox reads never overwrite newer UI rows. */
  static final class ReloadGate {
    private final AtomicLong generation = new AtomicLong();

    long begin() { return generation.incrementAndGet(); }

    void invalidate() { generation.incrementAndGet(); }

    boolean isLatest(long gen) { return generation.get() == gen; }
  }

  /** Synthesizes a short 16-bit mono PCM sine chime purely via javax.sound.sampled (zero AWT). */
  static byte[] synthesizeChimePcm(boolean critical) {
    if (critical) {
      byte[] p1 = sineTonePcm(CHIME_SAMPLE_RATE, 880.0, 140, 0.35);
      byte[] gap = new byte[(int) (CHIME_SAMPLE_RATE * 0.05) * 2];
      byte[] p2 = sineTonePcm(CHIME_SAMPLE_RATE, 1174.66, 180, 0.35);
      byte[] out = new byte[p1.length + gap.length + p2.length];
      System.arraycopy(p1, 0, out, 0, p1.length);
      System.arraycopy(p2, 0, out, p1.length + gap.length, p2.length);
      return out;
    }
    return sineTonePcm(CHIME_SAMPLE_RATE, 783.99, 160, 0.30);
  }

  private static byte[] sineTonePcm(float sampleRate, double freqHz, int durationMs, double amplitude) {
    int samples = Math.max(1, (int) (sampleRate * durationMs / 1000.0));
    byte[] buf = new byte[samples * 2];
    int fadeSamples = Math.min(samples / 6, Math.max(1, (int) (sampleRate * 0.015)));
    for (int i = 0; i < samples; i++) {
      double env = 1.0;
      if (i < fadeSamples) env = (double) i / fadeSamples;
      else if (i > samples - fadeSamples) env = (double) (samples - i) / fadeSamples;
      short val = (short) Math.round(
          Math.sin(2.0 * Math.PI * freqHz * i / sampleRate) * amplitude * env * Short.MAX_VALUE);
      buf[2 * i] = (byte) (val & 0xFF);
      buf[2 * i + 1] = (byte) ((val >>> 8) & 0xFF);
    }
    return buf;
  }

  enum PopupDecision { SKIP_DUPLICATE, SHOW_NEW, REPLACE_ACTIVE, KEEP_HIGHER_PRIORITY }

  /**
   * Pure popup coordination state (unit-testable headless): prevents duplicate popups for the
   * same {@code alertId#revision}, ensures at most one non-modal alert popup is open at a time,
   * and never lets a lower-priority alert (e.g. INFO at the tail of a SYNC_RESULT burst)
   * overwrite an open higher-priority popup (e.g. CRITICAL). Updates of the same alertId and
   * ALL_CLEAR always replace.
   */
  static final class PopupTracker {
    private final Set<String> shownKeys = new HashSet<>();
    private String activeAlertId;
    private String activePriority;

    PopupDecision onIncoming(String alertId, long revision) {
      return onIncoming(alertId, revision, null, null);
    }

    PopupDecision onIncoming(String alertId, long revision, String priority, String category) {
      String key = alertId + "#" + revision;
      if (!shownKeys.add(key)) return PopupDecision.SKIP_DUPLICATE;
      boolean replacing = activeAlertId != null;
      if (replacing
          && !activeAlertId.equals(alertId)
          && !"ALL_CLEAR".equalsIgnoreCase(category)
          && priority != null && activePriority != null
          && priorityRank(priority) < priorityRank(activePriority)) {
        return PopupDecision.KEEP_HIGHER_PRIORITY;
      }
      activeAlertId = alertId;
      activePriority = priority;
      return replacing ? PopupDecision.REPLACE_ACTIVE : PopupDecision.SHOW_NEW;
    }

    boolean onClosedOrCancelled(String alertId) {
      if (activeAlertId != null && activeAlertId.equals(alertId)) {
        activeAlertId = null;
        activePriority = null;
        return true;
      }
      return false;
    }

    String activeAlertId() { return activeAlertId; }

    String activePriority() { return activePriority; }
  }

  /**
   * Pure, headless-testable action controller for the single reused non-modal alert popup.
   * Coordinates {@link PopupTracker} with direct button {@link ActionEvent} filters
   * ({@code ACKNOWLEDGE}, {@code LATER}), OS window dismiss ({@code onHidden}), and guarded
   * programmatic resets/hides so JavaFX {@code Dialog.setResult(null)} (which synchronously fires
   * {@code close() -> onHidden}) never clobbers the newly bound alert and {@code ACK_USER} fires
   * reliably on 1st, 2nd, 3rd+ popup shows without double-firing.
   */
  static final class PopupActionController<T> {
    private final PopupTracker tracker;
    private final Function<T, String> alertIdOf;
    private final Function<T, Long> revisionOf;
    private final Consumer<T> ackHandler;
    private final Runnable hidePopup;
    private T activeItem;
    private String lastAckedKey;
    private boolean programmaticClose;

    PopupActionController(PopupTracker tracker,
                          Function<T, String> alertIdOf,
                          Function<T, Long> revisionOf,
                          Consumer<T> ackHandler,
                          Runnable hidePopup) {
      this.tracker = tracker;
      this.alertIdOf = alertIdOf;
      this.revisionOf = revisionOf;
      this.ackHandler = ackHandler;
      this.hidePopup = hidePopup;
    }

    void runProgrammaticPopupOp(Runnable op) {
      boolean prev = programmaticClose;
      programmaticClose = true;
      try {
        op.run();
      } finally {
        programmaticClose = prev;
      }
    }

    void bindActive(T item) {
      this.activeItem = item;
    }

    T activeItem() {
      return activeItem;
    }

    boolean onAcknowledgeAction() {
      T target = activeItem;
      if (target == null) {
        runProgrammaticPopupOp(hidePopup);
        return false;
      }
      String id = alertIdOf.apply(target);
      String key = id + "#" + revisionOf.apply(target);
      activeItem = null;
      tracker.onClosedOrCancelled(id);
      boolean dispatched = false;
      if (!key.equals(lastAckedKey)) {
        lastAckedKey = key;
        ackHandler.accept(target);
        dispatched = true;
      }
      runProgrammaticPopupOp(hidePopup);
      return dispatched;
    }

    void onLaterAction() {
      T target = activeItem;
      activeItem = null;
      if (target != null) {
        tracker.onClosedOrCancelled(alertIdOf.apply(target));
      }
      runProgrammaticPopupOp(hidePopup);
    }

    void onDialogHidden(ButtonType result) {
      if (programmaticClose) return;
      T target = activeItem;
      activeItem = null;
      if (target == null) return;
      String id = alertIdOf.apply(target);
      tracker.onClosedOrCancelled(id);
      if (result == ACKNOWLEDGE_BUTTON) {
        String key = id + "#" + revisionOf.apply(target);
        if (!key.equals(lastAckedKey)) {
          lastAckedKey = key;
          ackHandler.accept(target);
        }
      }
    }

    boolean closeIfShowing(String alertId) {
      if (!tracker.onClosedOrCancelled(alertId)) return false;
      closeActive();
      return true;
    }

    void closeActive() {
      T target = activeItem;
      activeItem = null;
      if (target != null) {
        tracker.onClosedOrCancelled(alertIdOf.apply(target));
      }
      runProgrammaticPopupOp(hidePopup);
    }
  }

  /**
   * Index of the Hero Card row: unacknowledged rows beat acknowledged ones, then highest
   * priority; ties keep the earliest index (rows are newest-first). Returns -1 when empty.
   */
  static <T> int heroIndex(List<? extends T> items, Predicate<? super T> acked,
                           Function<? super T, String> priority) {
    int best = -1;
    for (int i = 0; i < items.size(); i++) {
      T r = items.get(i);
      if (best < 0) { best = i; continue; }
      T b = items.get(best);
      boolean ra = acked.test(r), ba = acked.test(b);
      if (ra != ba) {
        if (!ra) best = i;
        continue;
      }
      if (priorityRank(priority.apply(r)) > priorityRank(priority.apply(b))) best = i;
    }
    return best;
  }

  static final class AlertRow {
    final AlertRecord record;
    final StringProperty alertId = new SimpleStringProperty();
    final StringProperty revision = new SimpleStringProperty();
    final StringProperty title = new SimpleStringProperty();
    final StringProperty instruction = new SimpleStringProperty();
    final StringProperty priority = new SimpleStringProperty();
    final StringProperty category = new SimpleStringProperty();
    final StringProperty receivedAt = new SimpleStringProperty();
    final BooleanProperty userAcked = new SimpleBooleanProperty(false);
    final StringProperty simulation = new SimpleStringProperty("SIMULATION");

    AlertRow(AlertRecord a, boolean acked) {
      this.record = a;
      alertId.set(a.alertId());
      revision.set(Long.toString(a.revision()));
      title.set(a.title());
      instruction.set(a.instruction() == null ? "" : a.instruction());
      priority.set(a.priority() == null ? "INFO" : a.priority());
      category.set(a.category() == null ? "—" : a.category());
      receivedAt.set(a.receivedAt() == null ? "" : a.receivedAt());
      userAcked.set(acked);
      simulation.set(a.simulation() ? "SIMULATION" : "LIVE");
    }
  }

  private volatile ClientConfig cfg;
  private InboxStore inbox;
  private volatile AlertClientEngine engine;
  private final ObservableList<AlertRow> rows = FXCollections.observableArrayList();
  private final PopupTracker popupTracker = new PopupTracker();
  private final PopupActionController<AlertRow> popupController = new PopupActionController<>(
      popupTracker,
      r -> r.alertId.get(),
      r -> r.record.revision(),
      this::triggerUserAck,
      this::hideActivePopupDialog);
  private final ReloadGate inboxReloadGate = new ReloadGate();
  private final AtomicBoolean initialInboxLoaded = new AtomicBoolean(false);
  private final AtomicBoolean chimePlaying = new AtomicBoolean(false);
  private final AtomicBoolean closed = new AtomicBoolean(false);
  private Dialog<ButtonType> activePopup;
  private Label popupHeaderLabel;
  private Label popupBodyLabel;
  private Dialog<String> activeSosDialog;

  private Label statusBadge;
  private Label locationLabel;
  private Label channelLabel;
  private Label errorLabel;
  private Label sosStatusLabel;
  private CheckBox soundBox;
  private TableView<AlertRow> table;

  // Priority Hero Card
  private VBox heroCard;
  private Label heroBadge;
  private Label heroTitle;
  private Label heroInstruction;
  private Label heroMeta;
  private Button heroAckBtn;
  private AlertRow displayedHero;

  private volatile MulticastWakeup wakeup;
  private volatile MulticastHintSubscriber hintSubscriber;
  private final AtomicBoolean multicastStarted = new AtomicBoolean(false);
  private volatile String discoveryNote = "";

  @Override
  public void start(Stage stage) {
    List<String> raw = getParameters().getRaw();
    cfg = ClientConfig.fromArgs(raw.toArray(new String[0]));
    System.out.println("AEGIS client (SIMULATION/TRAINING) device=" + cfg.deviceId()
        + " target=" + cfg.host() + ":" + cfg.port() + " inbox=" + cfg.inboxDb());
    inbox = new InboxStore(cfg.inboxDb(), cfg.deviceId());

    Label banner = new Label("⚠ SIMULATION / TRAINING ONLY — TRẠM NHẬN CẢNH BÁO KHẨN CẤP AEGIS-EBS ⚠");
    banner.setStyle("-fx-background-color:#991b1b;-fx-text-fill:white;-fx-font-weight:bold;-fx-padding:8 14;");
    banner.setMaxWidth(Double.MAX_VALUE);

    statusBadge = new Label(cfg.autoDiscover() ? "ĐANG TÌM MÁY CHỦ..." : "ĐANG KẾT NỐI...");
    statusBadge.setStyle("-fx-background-color:#d97706;-fx-text-fill:white;-fx-font-weight:bold;-fx-padding:4 10;-fx-background-radius:6;");
    locationLabel = new Label("Thiết bị: " + cfg.deviceId() + " → " + cfg.host() + ":" + cfg.port());
    locationLabel.setStyle("-fx-text-fill:#f8fafc;-fx-font-size:13;-fx-font-weight:bold;");
    Region headSpacer = new Region();
    HBox.setHgrow(headSpacer, Priority.ALWAYS);
    HBox headerRow = new HBox(10, locationLabel, headSpacer, statusBadge);
    headerRow.setAlignment(Pos.CENTER_LEFT);
    headerRow.setPadding(new Insets(8, 14, 4, 14));

    channelLabel = new Label("Fast channel: đang khởi tạo kênh multicast Ed25519...");
    channelLabel.setStyle("-fx-padding:0 14 4 14;-fx-font-size:11;-fx-text-fill:#94a3b8;");
    channelLabel.setWrapText(true);

    errorLabel = new Label("");
    errorLabel.setStyle("-fx-padding:0 14 6 14;-fx-font-size:11;-fx-text-fill:#fbbf24;");
    errorLabel.setWrapText(true);
    errorLabel.setVisible(false);
    errorLabel.setManaged(false);

    heroCard = buildHeroCard();

    table = new TableView<>(rows);
    table.getSelectionModel().setSelectionMode(SelectionMode.SINGLE);
    table.setPlaceholder(new Label("Chưa có cảnh báo đang hiệu lực. Hộp thư bền vững: " + cfg.inboxDb()));
    table.getColumns().setAll(List.of(
        priorityCol(),
        col("Loại", 105, r -> r.category),
        col("Tiêu đề", 320, r -> r.title),
        col("Rev", 45, r -> r.revision),
        col("Nhận lúc (UTC)", 175, r -> r.receivedAt),
        ackCol(),
        col("Nhãn", 90, r -> r.simulation)));
    table.getSelectionModel().selectedItemProperty().addListener((obs, o, sel) -> {
      if (sel != null) showHero(sel);
    });
    VBox.setVgrow(table, Priority.ALWAYS);

    Button ackButton = noMnemonicButton("✓ Xác nhận dòng đang chọn (ACK_USER)");
    ackButton.setStyle("-fx-background-color:#15803d;-fx-text-fill:white;-fx-font-weight:bold;-fx-background-radius:6;-fx-padding:7 12;");
    ackButton.setMinWidth(Region.USE_PREF_SIZE);
    ackButton.setOnAction(ev -> {
      AlertRow row = table.getSelectionModel().getSelectedItem();
      if (row != null) triggerUserAck(row);
    });

    Button sosButton = noMnemonicButton("🆘 BÁO SỰ CỐ / SOS");
    sosButton.setStyle("-fx-background-color:#dc2626;-fx-text-fill:white;-fx-font-weight:bold;-fx-background-radius:6;-fx-padding:7 14;");
    sosButton.setMinWidth(Region.USE_PREF_SIZE);
    sosButton.setOnAction(ev -> openSosDialog());

    Button syncButton = noMnemonicButton("Đồng bộ ngay (SYNC)");
    syncButton.setStyle("-fx-background-color:#334155;-fx-text-fill:white;-fx-background-radius:6;-fx-padding:7 12;");
    syncButton.setMinWidth(Region.USE_PREF_SIZE);
    syncButton.setOnAction(ev -> {
      AlertClientEngine eng = engine;
      if (eng == null) return;
      syncButton.setDisable(true);
      eng.requestSyncAsync().whenComplete((ok, err) ->
          Platform.runLater(() -> syncButton.setDisable(false)));
    });

    sosStatusLabel = new Label("");
    sosStatusLabel.setStyle("-fx-text-fill:#fde047;-fx-font-size:12;-fx-font-weight:bold;");
    sosStatusLabel.setWrapText(true);
    sosStatusLabel.setMaxWidth(Double.MAX_VALUE);
    sosStatusLabel.setMinHeight(Region.USE_PREF_SIZE);
    sosStatusLabel.setVisible(false);
    sosStatusLabel.setManaged(false);

    soundBox = noMnemonicCheckBox("Âm thanh cảnh báo");
    soundBox.setSelected(cfg.soundEnabled());
    soundBox.setStyle("-fx-text-fill:#e2e8f0;");
    soundBox.setMinWidth(Region.USE_PREF_SIZE);

    Region spacer = new Region();
    HBox.setHgrow(spacer, Priority.ALWAYS);
    HBox buttons = new HBox(10, ackButton, sosButton, syncButton, spacer, soundBox);
    buttons.setAlignment(Pos.CENTER_LEFT);

    VBox bottomBar = new VBox(6, sosStatusLabel, buttons);
    bottomBar.setPadding(new Insets(10, 14, 10, 14));
    bottomBar.setStyle("-fx-background-color:#1e293b;-fx-border-color:#334155;-fx-border-width:1 0 0 0;");

    VBox center = new VBox(10, heroCard, table);
    center.setPadding(new Insets(8, 14, 8, 14));
    BorderPane root = new BorderPane();
    root.setStyle("-fx-background-color:#0f172a;-fx-font-family:'SF Pro Text','Segoe UI',sans-serif;");
    VBox top = new VBox(banner, headerRow, channelLabel, errorLabel);
    top.setStyle("-fx-background-color:#1e293b;-fx-border-color:#334155;-fx-border-width:0 0 1 0;");
    root.setTop(top);
    root.setCenter(center);
    root.setBottom(bottomBar);

    reloadFromInbox();

    stage.setTitle("AEGIS Workstation Client — SIMULATION — " + cfg.deviceId());
    stage.setScene(new Scene(root, 1080, 700));
    stage.setOnCloseRequest(ev -> shutdown());
    stage.show();

    // Run blocking UDP discovery, multicast join, and TLS connect off the JavaFX Application Thread
    Thread.ofVirtual().name("aegis-client-bootstrap").start(this::bootstrapConnection);
  }

  static AlertClientEngine.EndpointSupplier createAutoEndpointSupplier(
      SSLContext sslContext,
      TrustedDiscovery.EndpointResolver resolver,
      Consumer<String> discoveryNoteSink) {
    return () -> {
      try {
        DiscoveryClient.TrustedServer ts = resolver.resolve(sslContext);
        String note = " (Trusted TLS discovery: " + ts.serverId() + ")";
        if (discoveryNoteSink != null) discoveryNoteSink.accept(note);
        System.out.println("[client] trusted discovery verified " + ts.serverId()
            + " at " + ts.serverHost() + ":" + ts.tlsPort());
        return new AlertClientEngine.Endpoint(ts.serverHost(), ts.tlsPort(), ts.serverId(), ts.nonce());
      } catch (DiscoveryRejectedException dre) {
        String reason = "Trusted discovery rejected: " + dre.getMessage();
        if (discoveryNoteSink != null) discoveryNoteSink.accept(" (" + reason + ")");
        System.err.println("[client] " + reason);
        throw new IOException(reason, dre);
      }
    };
  }

  private void bootstrapConnection() {
    final ClientConfig finalCfg = cfg;
    if (closed.get()) return;
    SSLContext sslCtx;
    try {
      if (finalCfg.clientKeystore() != null
          && (finalCfg.clientKeystorePassword() == null || finalCfg.clientKeystorePassword().isBlank())) {
        throw new IOException(
            "clientKeystorePassword required when clientKeystore is set (--client-keypass or AEGIS_CLIENT_KEYPASS)");
      }
      sslCtx = TlsSupport.clientContext(
          finalCfg.truststore(), finalCfg.truststorePassword(),
          finalCfg.clientKeystore(), finalCfg.clientKeystorePassword());
    } catch (IOException ex) {
      System.err.println("[client] TLS context initialization failed: " + ex.getMessage());
      Platform.runLater(() -> {
        statusBadge.setText("FAILED");
        statusBadge.setStyle("-fx-background-color:#b91c1c;-fx-text-fill:white;-fx-font-weight:bold;-fx-padding:4 10;-fx-background-radius:6;");
        errorLabel.setText("Lỗi khởi tạo TLS/mTLS: " + ex.getMessage());
        errorLabel.setVisible(true);
        errorLabel.setManaged(true);
      });
      return;
    }

    AlertClientEngine.EndpointSupplier endpointSupplier = finalCfg.autoDiscover()
        ? createAutoEndpointSupplier(
            sslCtx,
            TrustedDiscovery.broadcast(finalCfg.discoveryPort(), TrustedDiscovery.DEFAULT_TIMEOUT_MS),
            note -> discoveryNote = note)
        : () -> new AlertClientEngine.Endpoint(finalCfg.host(), finalCfg.port());

    AlertClientEngine eng = new AlertClientEngine(
        finalCfg, inbox,
        (host, port) -> TlsSupport.createVerifiedSocket(sslCtx, host, port, 5_000),
        endpointSupplier,
        Thread::sleep, Clock.systemUTC(), new Random(), new EngineListener(), true);
    engine = eng;
    if (!finalCfg.autoDiscover()) {
      startMulticastWakeupOnce(finalCfg, finalCfg.host());
    }
    if (closed.get()) {
      eng.close();
      return;
    }
    eng.start();
  }

  private VBox buildHeroCard() {
    heroBadge = new Label("TRẠNG THÁI BÌNH THƯỜNG");
    heroBadge.setStyle("-fx-background-color:#15803d;-fx-text-fill:white;-fx-font-weight:bold;-fx-padding:3 10;-fx-background-radius:4;");
    heroMeta = new Label("");
    heroMeta.setStyle("-fx-text-fill:#cbd5e1;-fx-font-size:11;");
    Region sp = new Region();
    HBox.setHgrow(sp, Priority.ALWAYS);
    HBox topRow = new HBox(10, heroBadge, sp, heroMeta);
    topRow.setAlignment(Pos.CENTER_LEFT);

    heroTitle = new Label("Không có cảnh báo đang hiệu lực");
    heroTitle.setStyle("-fx-text-fill:white;-fx-font-size:20;-fx-font-weight:bold;");
    heroTitle.setWrapText(true);
    heroTitle.setMaxWidth(Double.MAX_VALUE);
    heroTitle.setMinHeight(Region.USE_PREF_SIZE);

    heroInstruction = new Label("Thiết bị sẵn sàng nhận cảnh báo khẩn cấp qua kênh TCP/TLS và Multicast có chữ ký Ed25519.");
    heroInstruction.setStyle("-fx-text-fill:#e2e8f0;-fx-font-size:14;");
    heroInstruction.setWrapText(true);
    heroInstruction.setMaxWidth(Double.MAX_VALUE);
    heroInstruction.setMinHeight(Region.USE_PREF_SIZE);

    heroAckBtn = noMnemonicButton("✓ XÁC NHẬN AN TOÀN / ĐÃ ĐỌC (GỬI ACK_USER)");
    heroAckBtn.setStyle("-fx-background-color:#16a34a;-fx-text-fill:white;-fx-font-size:14;-fx-font-weight:bold;-fx-padding:8 18;-fx-background-radius:6;-fx-cursor:hand;");
    heroAckBtn.setMinWidth(Region.USE_PREF_SIZE);
    heroAckBtn.setVisible(false);
    heroAckBtn.setManaged(false);
    heroAckBtn.setOnAction(e -> {
      if (displayedHero != null) triggerUserAck(displayedHero);
    });

    VBox card = new VBox(8, topRow, heroTitle, heroInstruction, heroAckBtn);
    card.setPadding(new Insets(14, 16, 14, 16));
    card.setMinHeight(Region.USE_PREF_SIZE);
    card.setStyle("-fx-background-color:#1e293b;-fx-background-radius:10;-fx-border-color:#22c55e;-fx-border-width:2;-fx-border-radius:10;");
    return card;
  }

  private void refreshHero() {
    AlertRow best = pickMostUrgentRow();
    showHero(best);
  }

  private AlertRow pickMostUrgentRow() {
    int i = heroIndex(rows, r -> r.userAcked.get(), r -> r.priority.get());
    return i < 0 ? null : rows.get(i);
  }

  static int priorityRank(String p) {
    return switch (p == null ? "" : p) {
      case "CRITICAL" -> 4;
      case "EMERGENCY" -> 3;
      case "WARNING" -> 2;
      default -> 1;
    };
  }

  private void showHero(AlertRow row) {
    displayedHero = row;
    if (row == null) {
      heroBadge.setText("BÌNH THƯỜNG · KHÔNG CÓ CẢNH BÁO");
      heroBadge.setStyle("-fx-background-color:#15803d;-fx-text-fill:white;-fx-font-weight:bold;-fx-padding:3 10;-fx-background-radius:4;");
      heroTitle.setText("Hệ thống sẵn sàng — Không có sự cố đang hiệu lực");
      heroInstruction.setText("Mọi cảnh báo khẩn cấp hoặc thông báo vận hành tòa nhà sẽ hiển thị ngay tại đây.");
      heroMeta.setText("");
      heroAckBtn.setVisible(false);
      heroAckBtn.setManaged(false);
      heroCard.setStyle("-fx-background-color:#1e293b;-fx-background-radius:10;-fx-border-color:#22c55e;-fx-border-width:2;-fx-border-radius:10;");
      return;
    }
    String pri = row.priority.get();
    String cat = row.category.get();
    boolean isAllClear = "ALL_CLEAR".equalsIgnoreCase(cat);
    String bg, border, badgeBg, badgeText;
    if (isAllClear) {
      bg = "#14532d"; border = "#22c55e"; badgeBg = "#16a34a"; badgeText = "✓ ĐÃ AN TOÀN · ALL-CLEAR";
    } else if ("CRITICAL".equals(pri)) {
      bg = "#450a0a"; border = "#ef4444"; badgeBg = "#dc2626"; badgeText = "🚨 TỐI KHẨN CẤP · CRITICAL";
    } else if ("EMERGENCY".equals(pri)) {
      bg = "#431407"; border = "#f97316"; badgeBg = "#ea580c"; badgeText = "⚠ KHẨN CẤP · EMERGENCY";
    } else if ("WARNING".equals(pri)) {
      bg = "#451a03"; border = "#f59e0b"; badgeBg = "#d97706"; badgeText = "⚠ CẢNH BÁO · WARNING";
    } else {
      bg = "#172554"; border = "#3b82f6"; badgeBg = "#2563eb"; badgeText = "ℹ THÔNG BÁO · INFO";
    }
    heroCard.setStyle("-fx-background-color:" + bg + ";-fx-background-radius:10;-fx-border-color:"
        + border + ";-fx-border-width:2.5;-fx-border-radius:10;");
    heroBadge.setText(badgeText + " · " + cat);
    heroBadge.setStyle("-fx-background-color:" + badgeBg + ";-fx-text-fill:white;-fx-font-weight:bold;-fx-padding:4 10;-fx-background-radius:4;");
    heroTitle.setText(row.title.get());
    heroInstruction.setText(row.instruction.get().isBlank() ? "(Không có hướng dẫn bổ sung)" : row.instruction.get());
    heroMeta.setText("Alert " + row.alertId.get() + " · rev " + row.revision.get()
        + (row.record.expiresAt() == null ? "" : " · Hết hạn: " + row.record.expiresAt()));

    boolean acked = row.userAcked.get();
    heroAckBtn.setVisible(true);
    heroAckBtn.setManaged(true);
    heroAckBtn.setDisable(acked);
    heroAckBtn.setText(acked ? "✓ BẠN ĐÃ XÁC NHẬN AN TOÀN (ACK_USER ĐÃ GHI)"
        : "✓ XÁC NHẬN AN TOÀN / ĐÃ ĐỌC (GỬI ACK_USER)");
    heroAckBtn.setStyle("-fx-background-color:" + (acked ? "#334155" : "#16a34a")
        + ";-fx-text-fill:white;-fx-font-size:14;-fx-font-weight:bold;-fx-padding:8 18;-fx-background-radius:6;");
  }

  private void triggerUserAck(AlertRow row) {
    AlertClientEngine eng = engine;
    if (row.userAcked.get() || eng == null) return;
    heroAckBtn.setDisable(true);
    eng.ackUserAsync(row.alertId.get(), cfg.userId()).thenAccept(ok -> Platform.runLater(() -> {
      if (Boolean.TRUE.equals(ok)) {
        inboxReloadGate.invalidate();
        row.userAcked.set(true);
        closePopup(row.alertId.get());
      }
      table.refresh();
      refreshHero();
    }));
  }

  private void setSosStatus(String text) {
    boolean show = text != null && !text.isBlank();
    sosStatusLabel.setText(show ? text : "");
    sosStatusLabel.setVisible(show);
    sosStatusLabel.setManaged(show);
  }

  private void openSosDialog() {
    AlertClientEngine eng = engine;
    if (eng == null) {
      setSosStatus("Chưa kết nối tới máy chủ.");
      return;
    }
    if (activeSosDialog != null && activeSosDialog.isShowing()) {
      if (activeSosDialog.getDialogPane().getScene() != null
          && activeSosDialog.getDialogPane().getScene().getWindow() instanceof Stage s) {
        s.toFront();
      }
      return;
    }
    Dialog<String> dlg = new Dialog<>();
    dlg.initModality(Modality.NONE);
    dlg.setTitle("Báo sự cố khẩn cấp (DEVICE_SOS)");
    dlg.setHeaderText("Gửi tín hiệu SOS từ " + formatLocation() + " tới Phòng trực An ninh (SIMULATION)");
    ButtonType sendBtn = new ButtonType("GỬI SOS NGAY", ButtonBar.ButtonData.OK_DONE);
    dlg.getDialogPane().getButtonTypes().addAll(sendBtn, ButtonType.CANCEL);
    disableMnemonicParsing(dlg.getDialogPane(), sendBtn, ButtonType.CANCEL);

    ComboBox<String> kind = new ComboBox<>(FXCollections.observableArrayList(
        "Phát hiện khói / cháy", "Rò rỉ nước / sự cố kỹ thuật", "Cúp điện / gián đoạn mạng",
        "Sự cố an ninh / người lạ", "Cần hỗ trợ y tế khẩn cấp"));
    kind.setValue("Phát hiện khói / cháy");
    kind.setMaxWidth(Double.MAX_VALUE);
    TextField noteField = new TextField();
    noteField.setPromptText("Ghi chú cụ thể (ví dụ: gần cầu thang bộ B, có mùi khét)...");

    VBox box = new VBox(8, new Label("Loại sự cố:"), kind, new Label("Ghi chú vị trí / tình huống:"), noteField);
    box.setPadding(new Insets(10));
    dlg.getDialogPane().setContent(box);
    dlg.setResultConverter(btn -> {
      if (btn != sendBtn) return null;
      String extra = noteField.getText().trim();
      return extra.isEmpty() ? kind.getValue() : kind.getValue() + " — " + extra;
    });
    dlg.setOnShowing(ev -> disableMnemonicParsing(dlg.getDialogPane(), sendBtn, ButtonType.CANCEL));
    dlg.setOnHidden(ev -> {
      if (activeSosDialog == dlg) activeSosDialog = null;
      String note = dlg.getResult();
      if (note == null) return;
      AlertClientEngine currentEng = engine;
      if (currentEng == null) {
        setSosStatus("Chưa kết nối tới máy chủ.");
        return;
      }
      setSosStatus("Đang gửi SOS...");
      currentEng.sendSos(note).thenAccept(res -> Platform.runLater(() -> {
        if (res.path("ok").asBoolean(false)) {
          setSosStatus("✓ Đã gửi SOS tới Phòng trực (id: " + res.path("sosId").asText() + ")");
        } else {
          setSosStatus("✕ Gửi SOS thất bại: " + res.path("message").asText(res.path("code").asText()));
        }
      }));
    });
    activeSosDialog = dlg;
    dlg.show();
  }

  private String formatLocation() {
    AlertClientEngine eng = engine;
    if (eng != null && eng.floorNumber() > 0) {
      String lbl = eng.zoneLabel().isBlank() ? eng.zoneCode() : eng.zoneCode() + " · " + eng.zoneLabel();
      return cfg.deviceId() + " (Tầng " + eng.floorNumber() + " · " + lbl + ")";
    }
    return cfg.deviceId();
  }

  private Dialog<ButtonType> ensureAlertPopup() {
    if (activePopup != null) return activePopup;
    Dialog<ButtonType> popup = new Dialog<>();
    popup.initModality(Modality.NONE);
    popup.setResizable(true);
    DialogPane pane = popup.getDialogPane();
    pane.getButtonTypes().setAll(ACKNOWLEDGE, LATER);
    disableMnemonicParsing(pane, ACKNOWLEDGE, LATER);

    popupHeaderLabel = new Label();
    popupHeaderLabel.setMnemonicParsing(false);
    popupHeaderLabel.setWrapText(true);
    popupHeaderLabel.setMaxWidth(Double.MAX_VALUE);
    popupHeaderLabel.setMinHeight(Region.USE_PREF_SIZE);

    popupBodyLabel = new Label();
    popupBodyLabel.setMnemonicParsing(false);
    popupBodyLabel.setWrapText(true);
    popupBodyLabel.setMaxWidth(Double.MAX_VALUE);
    popupBodyLabel.setMinHeight(Region.USE_PREF_SIZE);
    popupBodyLabel.setStyle("-fx-font-size:13;-fx-text-fill:#0f172a;-fx-padding:4 2;");

    VBox content = new VBox(10, popupHeaderLabel, popupBodyLabel);
    content.setPadding(new Insets(12));
    content.setPrefWidth(480);
    content.setMinHeight(Region.USE_PREF_SIZE);
    pane.setContent(content);
    pane.setMinHeight(Region.USE_PREF_SIZE);

    Node ackNode = pane.lookupButton(ACKNOWLEDGE);
    if (ackNode instanceof Button ackBtn) {
      ackBtn.addEventFilter(ActionEvent.ACTION, ev -> {
        ev.consume();
        popupController.onAcknowledgeAction();
      });
    }
    Node laterNode = pane.lookupButton(LATER);
    if (laterNode instanceof Button laterBtn) {
      laterBtn.addEventFilter(ActionEvent.ACTION, ev -> {
        ev.consume();
        popupController.onLaterAction();
      });
    }

    popup.setOnShowing(ev -> disableMnemonicParsing(pane, ACKNOWLEDGE, LATER));
    popup.setOnHidden(ev -> popupController.onDialogHidden(popup.getResult()));
    activePopup = popup;
    return popup;
  }

  private void showAlertPopup(AlertRow row) {
    AlertRecord alert = row.record;
    boolean allClear = "ALL_CLEAR".equalsIgnoreCase(alert.category());
    String title = allClear ? "SIMULATION — Đã an toàn (All-Clear)" : "SIMULATION — Cảnh báo khẩn cấp";
    String header = (allClear ? "✓ ĐÃ AN TOÀN — " : "⚠ " + alert.priority() + " — ") + alert.title();
    String body = (alert.instruction() == null ? "" : alert.instruction() + "\n\n")
        + "Alert: " + alert.alertId() + " rev " + alert.revision()
        + " | Mức độ: " + alert.priority() + " | Loại: " + alert.category()
        + "\nHết hạn: " + (alert.expiresAt() == null ? "—" : alert.expiresAt())
        + "\n\nSIMULATION / TRAINING — Bấm Xác nhận để ghi nhận ACK_USER về máy chủ.";
    String headerBg = allClear ? "#15803d" : switch (alert.priority() == null ? "" : alert.priority()) {
      case "CRITICAL" -> "#991b1b";
      case "EMERGENCY" -> "#c2410c";
      case "WARNING" -> "#b45309";
      default -> "#1d4ed8";
    };

    // Reuse a SINGLE non-modal Dialog across WARNING <-> INFORMATION/ALL_CLEAR transitions
    // so we never destroy/recreate Win32 top-level windows mid-pulse.
    Dialog<ButtonType> popup = ensureAlertPopup();
    popup.setTitle(title);
    popupHeaderLabel.setText(header);
    popupHeaderLabel.setStyle("-fx-background-color:" + headerBg
        + ";-fx-text-fill:white;-fx-font-size:14;-fx-font-weight:bold;"
        + "-fx-padding:10 14;-fx-background-radius:6;");
    popupBodyLabel.setText(body);
    disableMnemonicParsing(popup.getDialogPane(), ACKNOWLEDGE, LATER);

    if (!popup.isShowing()) {
      // Reset cached Dialog result BEFORE binding active row and inside programmatic guard:
      // JavaFX Dialog.setResult(null) invalidates resultProperty -> synchronously fires close()/onHidden.
      popupController.runProgrammaticPopupOp(() -> popup.setResult(null));
      popupController.bindActive(row);
      popup.show();
    } else {
      popupController.bindActive(row);
      popup.getDialogPane().requestLayout();
      if (popup.getDialogPane().getScene() != null
          && popup.getDialogPane().getScene().getWindow() instanceof Stage s) {
        s.sizeToScene();
      }
    }
  }

  private void closePopup(String alertId) {
    popupController.closeIfShowing(alertId);
  }

  private void closeActivePopupInternal() {
    popupController.closeActive();
  }

  private void hideActivePopupDialog() {
    Dialog<ButtonType> popup = activePopup;
    if (popup != null && popup.isShowing()) {
      popup.hide();
    }
  }

  private void closeSosDialogInternal() {
    Dialog<String> dlg = activeSosDialog;
    activeSosDialog = null;
    if (dlg != null && dlg.isShowing()) {
      dlg.setResult(null);
      dlg.hide();
    }
  }

  private void playAlertChimeAsync(boolean critical) {
    if (closed.get() || !chimePlaying.compareAndSet(false, true)) return;
    Thread.ofVirtual().name("aegis-client-chime").start(() -> {
      try {
        byte[] pcm = synthesizeChimePcm(critical);
        AudioFormat fmt = new AudioFormat(CHIME_SAMPLE_RATE, 16, 1, true, false);
        DataLine.Info info = new DataLine.Info(SourceDataLine.class, fmt);
        if (!AudioSystem.isLineSupported(info)) return;
        try (SourceDataLine line = (SourceDataLine) AudioSystem.getLine(info)) {
          line.open(fmt);
          line.start();
          line.write(pcm, 0, pcm.length);
          line.drain();
          line.stop();
        }
      } catch (Throwable ignored) {
        // Headless or busy audio driver must never block or fail UI
      } finally {
        chimePlaying.set(false);
      }
    });
  }

  @Override
  public void stop() { shutdown(); }

  private void shutdown() {
    closed.set(true);
    try {
      Platform.runLater(() -> {
        closeActivePopupInternal();
        closeSosDialogInternal();
      });
    } catch (Throwable ignored) {}
    MulticastHintSubscriber sub = hintSubscriber;
    if (sub != null) sub.close();
    AlertClientEngine eng = engine;
    if (eng != null) eng.close();
    if (inbox != null) inbox.close();
  }

  private void startMulticastWakeupOnce(ClientConfig activeCfg, String targetHost) {
    if (closed.get() || !multicastStarted.compareAndSet(false, true)) return;
    if (!activeCfg.multicastEnabled()) {
      Platform.runLater(() -> channelLabel.setText(
          "Fast channel: multicast tắt — cảnh báo đến qua TLS push" + discoveryNote));
      return;
    }
    String where = activeCfg.multicastGroup() + ":" + activeCfg.multicastPort();
    MulticastWakeup w = new MulticastWakeup(
        inbox::knownRevisions,
        () -> {
          AlertClientEngine e = engine;
          return e != null && e.requestSync();
        },
        hint -> Platform.runLater(() -> {
          MulticastWakeup cur = wakeup;
          long recv = cur == null ? 0 : cur.hintsReceived();
          long rej = cur == null ? 0 : cur.hintsRejected();
          long syncs = cur == null ? 0 : cur.syncsTriggered();
          long skipped = cur == null ? 0 : cur.hintsIgnoredOutOfScope();
          String scopeNote = skipped > 0 ? ", khác tầng bỏ qua " + skipped : "";
          channelLabel.setText("Fast channel: multicast " + where
              + " — signed hints " + recv + " (giả bị chặn " + rej + scopeNote
              + "), SYNC đánh thức " + syncs
              + " — cuối " + hint.alertId() + " rev " + hint.revision() + " lúc "
              + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")) + discoveryNote);
        }),
        () -> {
          AlertClientEngine e = engine;
          return e == null ? null : e.hintPublicKey();
        },
        System::currentTimeMillis,
        () -> {
          AlertClientEngine e = engine;
          return (e != null && e.floorNumber() > 0) ? e.floorNumber() : null;
        },
        () -> {
          AlertClientEngine e = engine;
          return (e != null && !e.zoneCode().isBlank()) ? e.zoneCode() : null;
        });
    wakeup = w;
    try {
      String nif = activeCfg.multicastInterface() != null ? activeCfg.multicastInterface()
          : MulticastSupport.interfaceToward(targetHost);
      MulticastHintSubscriber sub = new MulticastHintSubscriber(new MulticastConfig(activeCfg.multicastGroup(),
          activeCfg.multicastPort(), 1, nif, true), w);
      if (closed.get()) {
        sub.close();
        return;
      }
      hintSubscriber = sub;
      Platform.runLater(() -> channelLabel.setText(
          "Fast channel: multicast " + where + " đã tham gia — chờ hint ký Ed25519" + discoveryNote));
    } catch (Exception e) {
      Platform.runLater(() -> channelLabel.setText(
          "Fast channel: multicast không khả dụng (" + e.getMessage()
              + ") — TLS push vẫn bảo đảm giao" + discoveryNote));
    }
  }

  private void reloadFromInbox() {
    InboxStore store = inbox;
    if (store == null || closed.get()) return;
    long gen = inboxReloadGate.begin();
    Thread.ofVirtual().name("aegis-client-inbox-reload").start(() -> {
      List<InboxStore.ActiveAlert> active;
      try {
        active = store.activeAlertsWithAck();
      } catch (Throwable ex) {
        if (!closed.get()) {
          System.err.println("[client] async inbox reload failed: " + ex.getMessage());
        }
        return;
      }
      Platform.runLater(() -> {
        if (closed.get() || !inboxReloadGate.isLatest(gen)) return;
        initialInboxLoaded.set(true);
        AlertRow prevSel = table.getSelectionModel().getSelectedItem();
        String prevSelId = prevSel == null ? null : prevSel.alertId.get();
        rows.clear();
        for (InboxStore.ActiveAlert a : active) {
          rows.add(new AlertRow(a.alert(), a.userAcked()));
        }
        refreshHero();
        if (prevSelId != null) {
          for (AlertRow r : rows) {
            if (prevSelId.equals(r.alertId.get())) {
              table.getSelectionModel().select(r);
              return;
            }
          }
        }
        if (displayedHero != null) table.getSelectionModel().select(displayedHero);
        else table.getSelectionModel().clearSelection();
      });
    });
  }

  private static TableColumn<AlertRow, String> col(String name, double width,
                                                   java.util.function.Function<AlertRow, StringProperty> f) {
    TableColumn<AlertRow, String> c = new TableColumn<>(name);
    c.setPrefWidth(width);
    c.setCellValueFactory(data -> f.apply(data.getValue()));
    return c;
  }

  private static TableColumn<AlertRow, String> priorityCol() {
    TableColumn<AlertRow, String> c = new TableColumn<>("Mức độ");
    c.setPrefWidth(100);
    c.setCellValueFactory(d -> d.getValue().priority);
    c.setCellFactory(col -> new TableCell<>() {
      @Override protected void updateItem(String item, boolean empty) {
        super.updateItem(item, empty);
        if (empty || item == null) { setText(null); setStyle(""); return; }
        setText(item);
        String bg = switch (item) {
          case "CRITICAL" -> "#dc2626";
          case "EMERGENCY" -> "#ea580c";
          case "WARNING" -> "#d97706";
          default -> "#2563eb";
        };
        setStyle("-fx-background-color:" + bg + ";-fx-text-fill:white;-fx-font-weight:bold;-fx-alignment:center;");
      }
    });
    return c;
  }

  private static TableColumn<AlertRow, Boolean> ackCol() {
    TableColumn<AlertRow, Boolean> c = new TableColumn<>("Xác nhận");
    c.setPrefWidth(115);
    c.setCellValueFactory(data -> data.getValue().userAcked);
    c.setCellFactory(col -> new TableCell<>() {
      @Override protected void updateItem(Boolean acked, boolean empty) {
        super.updateItem(acked, empty);
        if (empty || acked == null) { setText(null); setStyle(""); return; }
        setText(acked ? "✓ Đã xác nhận" : "● Chờ xác nhận");
        setStyle("-fx-font-weight:bold;-fx-text-fill:" + (acked ? "#15803d" : "#dc2626") + ";");
      }
    });
    return c;
  }

  private final class EngineListener implements ClientListener {
    @Override
    public void onState(AlertClientEngine.State oldState, AlertClientEngine.State newState) {
      System.out.println("[client] state " + oldState + " -> " + newState);
      AlertClientEngine eng = engine;
      AlertClientEngine.Endpoint ep = eng == null ? null : eng.currentEndpoint();
      if (newState == AlertClientEngine.State.ONLINE && ep != null && !multicastStarted.get()) {
        ClientConfig c = cfg;
        Thread.ofVirtual().name("aegis-client-mcast-init")
            .start(() -> startMulticastWakeupOnce(c, ep.host()));
      }
      Platform.runLater(() -> {
        statusBadge.setText(newState.name());
        String bg = switch (newState) {
          case ONLINE -> "#15803d";
          case RECONNECTING, CONNECTING -> "#d97706";
          case FAILED, STOPPED -> "#b91c1c";
          default -> "#475569";
        };
        statusBadge.setStyle("-fx-background-color:" + bg
            + ";-fx-text-fill:white;-fx-font-weight:bold;-fx-padding:4 10;-fx-background-radius:6;");
        String target = ep != null ? (ep.host() + ":" + ep.port()) : (cfg.host() + ":" + cfg.port());
        locationLabel.setText("Thiết bị: " + formatLocation() + " → " + target);
        if (newState == AlertClientEngine.State.ONLINE) {
          errorLabel.setText("");
          errorLabel.setVisible(false);
          errorLabel.setManaged(false);
          reloadFromInbox();
        }
      });
    }

    @Override
    public void onAlert(AlertRecord alert, boolean fresh) {
      if (!fresh) return;
      Platform.runLater(() -> {
        inboxReloadGate.invalidate();
        rows.removeIf(r -> r.alertId.get().equals(alert.alertId()));
        AlertRow row = new AlertRow(alert, false);
        rows.add(0, row);
        refreshHero();
        // Select the Hero Card row (highest-priority active alert), not blindly the newest
        // SYNC_RESULT row, so the bottom-bar ACK button targets what the user is looking at.
        if (displayedHero != null) table.getSelectionModel().select(displayedHero);
        else table.getSelectionModel().clearSelection();
        if (soundBox.isSelected()) {
          boolean critical = "CRITICAL".equals(row.priority.get()) || "EMERGENCY".equals(row.priority.get());
          playAlertChimeAsync(critical);
        }
        PopupDecision decision = popupTracker.onIncoming(
            alert.alertId(), alert.revision(), row.priority.get(), alert.category());
        if (decision == PopupDecision.SHOW_NEW || decision == PopupDecision.REPLACE_ACTIVE) {
          showAlertPopup(row);
        }
        if (!initialInboxLoaded.get()) {
          reloadFromInbox();
        }
      });
    }

    @Override
    public void onCancel(String alertId, long revision, String reason) {
      Platform.runLater(() -> {
        inboxReloadGate.invalidate();
        closePopup(alertId);
        rows.removeIf(r -> r.alertId.get().equals(alertId));
        refreshHero();
      });
    }

    @Override
    public void onError(String context, Throwable error) {
      Platform.runLater(() -> {
        // Keep multicast Ed25519 channelLabel intact; report transient network errors on errorLabel.
        errorLabel.setText("Lỗi mạng (" + context + "): "
            + (error == null || error.getMessage() == null ? "" : error.getMessage()));
        errorLabel.setVisible(true);
        errorLabel.setManaged(true);
      });
    }
  }

  public static void main(String[] args) {
    launch(args);
  }
}
