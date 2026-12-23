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
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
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
import javafx.stage.Stage;

import java.awt.Toolkit;
import java.time.Clock;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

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

  private static final ButtonType ACKNOWLEDGE = new ButtonType("Xác nhận an toàn (ACK_USER)", ButtonBar.ButtonData.OK_DONE);
  private static final ButtonType LATER = new ButtonType("Để sau", ButtonBar.ButtonData.CANCEL_CLOSE);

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

  private ClientConfig cfg;
  private InboxStore inbox;
  private AlertClientEngine engine;
  private final ObservableList<AlertRow> rows = FXCollections.observableArrayList();
  private final Map<String, Alert> openPopups = new ConcurrentHashMap<>();

  private Label statusBadge;
  private Label locationLabel;
  private Label channelLabel;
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

    Label banner = new Label("⚠ SIMULATION / TRAINING ONLY — TRẠM NHẬN CẢNH BÁO KHẨN CẤP AEGIS-EBS ⚠");
    banner.setStyle("-fx-background-color:#991b1b;-fx-text-fill:white;-fx-font-weight:bold;-fx-padding:8 14;");
    banner.setMaxWidth(Double.MAX_VALUE);

    statusBadge = new Label("ĐANG KẾT NỐI...");
    statusBadge.setStyle("-fx-background-color:#d97706;-fx-text-fill:white;-fx-font-weight:bold;-fx-padding:4 10;-fx-background-radius:6;");
    locationLabel = new Label("Thiết bị: " + cfg.deviceId() + " → " + cfg.host() + ":" + cfg.port());
    locationLabel.setStyle("-fx-text-fill:#f8fafc;-fx-font-size:13;-fx-font-weight:bold;");
    Region headSpacer = new Region();
    HBox.setHgrow(headSpacer, Priority.ALWAYS);
    HBox headerRow = new HBox(10, locationLabel, headSpacer, statusBadge);
    headerRow.setAlignment(Pos.CENTER_LEFT);
    headerRow.setPadding(new Insets(8, 14, 4, 14));

    channelLabel = new Label();
    channelLabel.setStyle("-fx-padding:0 14 8 14;-fx-font-size:11;-fx-text-fill:#94a3b8;");
    channelLabel.setWrapText(true);
    startMulticastWakeup();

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

    Button ackButton = new Button("✓ Xác nhận dòng đang chọn (ACK_USER)");
    ackButton.setStyle("-fx-background-color:#15803d;-fx-text-fill:white;-fx-font-weight:bold;-fx-background-radius:6;-fx-padding:7 12;");
    ackButton.setOnAction(ev -> {
      AlertRow row = table.getSelectionModel().getSelectedItem();
      if (row != null) triggerUserAck(row);
    });

    Button sosButton = new Button("🆘 BÁO SỰ CỐ / SOS");
    sosButton.setStyle("-fx-background-color:#dc2626;-fx-text-fill:white;-fx-font-weight:bold;-fx-background-radius:6;-fx-padding:7 14;");
    sosButton.setOnAction(ev -> openSosDialog());

    Button syncButton = new Button("Đồng bộ ngay (SYNC)");
    syncButton.setStyle("-fx-background-color:#334155;-fx-text-fill:white;-fx-background-radius:6;-fx-padding:7 12;");
    syncButton.setOnAction(ev -> engine.requestSync());

    sosStatusLabel = new Label("");
    sosStatusLabel.setStyle("-fx-text-fill:#fde047;-fx-font-size:12;-fx-font-weight:bold;");

    soundBox = new CheckBox("Âm thanh cảnh báo");
    soundBox.setSelected(cfg.soundEnabled());
    soundBox.setStyle("-fx-text-fill:#e2e8f0;");

    Region spacer = new Region();
    HBox.setHgrow(spacer, Priority.ALWAYS);
    HBox buttons = new HBox(10, ackButton, sosButton, syncButton, sosStatusLabel, spacer, soundBox);
    buttons.setAlignment(Pos.CENTER_LEFT);
    buttons.setPadding(new Insets(10, 14, 10, 14));
    buttons.setStyle("-fx-background-color:#1e293b;-fx-border-color:#334155;-fx-border-width:1 0 0 0;");

    VBox center = new VBox(10, heroCard, table);
    center.setPadding(new Insets(8, 14, 8, 14));
    BorderPane root = new BorderPane();
    root.setStyle("-fx-background-color:#0f172a;-fx-font-family:'SF Pro Text','Segoe UI',sans-serif;");
    VBox top = new VBox(banner, headerRow, channelLabel);
    top.setStyle("-fx-background-color:#1e293b;-fx-border-color:#334155;-fx-border-width:0 0 1 0;");
    root.setTop(top);
    root.setCenter(center);
    root.setBottom(buttons);

    reloadFromInbox();

    stage.setTitle("AEGIS Workstation Client — SIMULATION — " + cfg.deviceId());
    stage.setScene(new Scene(root, 1080, 700));
    stage.setOnCloseRequest(ev -> shutdown());
    stage.show();

    engine.start();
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

    heroInstruction = new Label("Thiết bị sẵn sàng nhận cảnh báo khẩn cấp qua kênh TCP/TLS và Multicast có chữ ký Ed25519.");
    heroInstruction.setStyle("-fx-text-fill:#e2e8f0;-fx-font-size:14;");
    heroInstruction.setWrapText(true);

    heroAckBtn = new Button("✓ XÁC NHẬN AN TOÀN / ĐÃ ĐỌC (GỬI ACK_USER)");
    heroAckBtn.setStyle("-fx-background-color:#16a34a;-fx-text-fill:white;-fx-font-size:14;-fx-font-weight:bold;-fx-padding:8 18;-fx-background-radius:6;-fx-cursor:hand;");
    heroAckBtn.setVisible(false);
    heroAckBtn.setManaged(false);
    heroAckBtn.setOnAction(e -> {
      if (displayedHero != null) triggerUserAck(displayedHero);
    });

    VBox card = new VBox(8, topRow, heroTitle, heroInstruction, heroAckBtn);
    card.setPadding(new Insets(14, 16, 14, 16));
    card.setStyle("-fx-background-color:#1e293b;-fx-background-radius:10;-fx-border-color:#22c55e;-fx-border-width:2;-fx-border-radius:10;");
    return card;
  }

  private void refreshHero() {
    AlertRow best = pickMostUrgentRow();
    showHero(best);
  }

  private AlertRow pickMostUrgentRow() {
    AlertRow best = null;
    for (AlertRow r : rows) {
      if (best == null) { best = r; continue; }
      if (r.userAcked.get() != best.userAcked.get()) {
        if (!r.userAcked.get()) best = r;
        continue;
      }
      if (priorityRank(r.priority.get()) > priorityRank(best.priority.get())) best = r;
    }
    return best;
  }

  private static int priorityRank(String p) {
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
    if (row.userAcked.get()) return;
    heroAckBtn.setDisable(true);
    engine.ackUserAsync(row.alertId.get(), cfg.userId()).thenAccept(ok -> Platform.runLater(() -> {
      if (Boolean.TRUE.equals(ok)) {
        row.userAcked.set(true);
        closePopup(row.alertId.get());
      }
      table.refresh();
      refreshHero();
    }));
  }

  private void openSosDialog() {
    Dialog<String> dlg = new Dialog<>();
    dlg.setTitle("Báo sự cố khẩn cấp (DEVICE_SOS)");
    dlg.setHeaderText("Gửi tín hiệu SOS từ " + formatLocation() + " tới Phòng trực An ninh (SIMULATION)");
    ButtonType sendBtn = new ButtonType("GỬI SOS NGAY", ButtonBar.ButtonData.OK_DONE);
    dlg.getDialogPane().getButtonTypes().addAll(sendBtn, ButtonType.CANCEL);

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

    dlg.showAndWait().ifPresent(note -> {
      sosStatusLabel.setText("Đang gửi SOS...");
      engine.sendSos(note).thenAccept(res -> Platform.runLater(() -> {
        if (res.path("ok").asBoolean(false)) {
          sosStatusLabel.setText("✓ Đã gửi SOS tới Phòng trực (id: " + res.path("sosId").asText() + ")");
        } else {
          sosStatusLabel.setText("✕ Gửi SOS thất bại: " + res.path("message").asText(res.path("code").asText()));
        }
      }));
    });
  }

  private String formatLocation() {
    if (engine != null && engine.floorNumber() > 0) {
      String lbl = engine.zoneLabel().isBlank() ? engine.zoneCode() : engine.zoneCode() + " · " + engine.zoneLabel();
      return cfg.deviceId() + " (Tầng " + engine.floorNumber() + " · " + lbl + ")";
    }
    return cfg.deviceId();
  }

  private void closePopup(String alertId) {
    Alert popup = openPopups.remove(alertId);
    if (popup != null && popup.isShowing()) {
      popup.close();
    }
  }

  @Override
  public void stop() { shutdown(); }

  private void shutdown() {
    for (Alert a : openPopups.values()) {
      try { Platform.runLater(a::close); } catch (Throwable ignored) {}
    }
    openPopups.clear();
    if (hintSubscriber != null) hintSubscriber.close();
    if (engine != null) engine.close();
    if (inbox != null) inbox.close();
  }

  private ClientConfig discover(ClientConfig c) {
    try {
      DiscoveryClient.UntrustedEndpoint ep = new DiscoveryClient(
          new DiscoveryClient.Config("255.255.255.255", c.discoveryPort(), 2000, null)).discoverUntrusted();
      discoveryNote = " (UDP discovery: " + ep.serverId() + ")";
      System.out.println("[client] discovered " + ep.serverId() + " at " + ep.serverHost() + ":" + ep.tlsPort());
      return c.withEndpoint(ep.serverHost(), ep.tlsPort());
    } catch (Exception e) {
      discoveryNote = " (UDP discovery failed, using localhost: " + e.getMessage() + ")";
      System.out.println("[client] discovery failed: " + e.getMessage());
      return c.withEndpoint("localhost", c.port());
    }
  }

  private void startMulticastWakeup() {
    if (!cfg.multicastEnabled()) {
      channelLabel.setText("Fast channel: multicast tắt — cảnh báo đến qua TLS push" + discoveryNote);
      return;
    }
    String where = cfg.multicastGroup() + ":" + cfg.multicastPort();
    wakeup = new MulticastWakeup(inbox::knownRevisions, () -> engine.requestSync(),
        hint -> Platform.runLater(() -> channelLabel.setText("Fast channel: multicast " + where
            + " — signed hints " + wakeup.hintsReceived() + " (giả bị chặn " + wakeup.hintsRejected()
            + "), SYNC đánh thức " + wakeup.syncsTriggered()
            + " — cuối " + hint.alertId() + " rev " + hint.revision() + " lúc "
            + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")) + discoveryNote)),
        () -> engine.hintPublicKey(), System::currentTimeMillis);
    try {
      String nif = cfg.multicastInterface() != null ? cfg.multicastInterface()
          : MulticastSupport.interfaceToward(cfg.host());
      hintSubscriber = new MulticastHintSubscriber(new MulticastConfig(cfg.multicastGroup(),
          cfg.multicastPort(), 1, nif, true), wakeup);
      channelLabel.setText("Fast channel: multicast " + where + " đã tham gia — chờ hint ký Ed25519" + discoveryNote);
    } catch (Exception e) {
      channelLabel.setText("Fast channel: multicast không khả dụng (" + e.getMessage()
          + ") — TLS push vẫn bảo đảm giao" + discoveryNote);
    }
  }

  private void reloadFromInbox() {
    rows.clear();
    for (InboxStore.ActiveAlert a : inbox.activeAlertsWithAck()) {
      rows.add(new AlertRow(a.alert(), a.userAcked()));
    }
    refreshHero();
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
        locationLabel.setText("Thiết bị: " + formatLocation() + " → " + cfg.host() + ":" + cfg.port());
        if (newState == AlertClientEngine.State.ONLINE) reloadFromInbox();
      });
    }

    @Override
    public void onAlert(AlertRecord alert, boolean fresh) {
      if (!fresh) return;
      Platform.runLater(() -> {
        rows.removeIf(r -> r.alertId.get().equals(alert.alertId()));
        AlertRow row = new AlertRow(alert, false);
        rows.add(0, row);
        table.getSelectionModel().select(row);
        refreshHero();
        if (soundBox.isSelected()) {
          try { Toolkit.getDefaultToolkit().beep(); } catch (Throwable ignored) { }
        }
        closePopup(alert.alertId());
        boolean allClear = "ALL_CLEAR".equalsIgnoreCase(alert.category());
        Alert popup = new Alert(allClear ? Alert.AlertType.INFORMATION : Alert.AlertType.WARNING,
            (alert.instruction() == null ? "" : alert.instruction() + "\n\n")
                + "Alert: " + alert.alertId() + " rev " + alert.revision()
                + " | Mức độ: " + alert.priority() + " | Loại: " + alert.category()
                + "\nHết hạn: " + (alert.expiresAt() == null ? "—" : alert.expiresAt())
                + "\n\nSIMULATION / TRAINING — Bấm Xác nhận để ghi nhận ACK_USER về máy chủ.",
            ACKNOWLEDGE, LATER);
        popup.setTitle(allClear ? "SIMULATION — Đã an toàn (All-Clear)" : "SIMULATION — Cảnh báo khẩn cấp");
        popup.setHeaderText((allClear ? "✓ ĐÃ AN TOÀN — " : "⚠ " + alert.priority() + " — ") + alert.title());
        openPopups.put(alert.alertId(), popup);
        popup.resultProperty().addListener((obs, was, choice) -> {
          openPopups.remove(alert.alertId(), popup);
          if (choice == ACKNOWLEDGE) triggerUserAck(row);
        });
        popup.show();
      });
    }

    @Override
    public void onCancel(String alertId, long revision, String reason) {
      Platform.runLater(() -> {
        closePopup(alertId);
        rows.removeIf(r -> r.alertId.get().equals(alertId));
        refreshHero();
      });
    }

    @Override
    public void onError(String context, Throwable error) {
      Platform.runLater(() -> channelLabel.setText("Lỗi (" + context + "): "
          + (error == null || error.getMessage() == null ? "" : error.getMessage())));
    }
  }

  public static void main(String[] args) {
    launch(args);
  }
}
