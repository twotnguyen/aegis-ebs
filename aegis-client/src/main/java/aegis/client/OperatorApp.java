package aegis.client;

import com.fasterxml.jackson.databind.JsonNode;
import javafx.animation.KeyFrame;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.Labeled;
import javafx.scene.control.ListCell;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.text.TextAlignment;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.util.Duration;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

/**
 * Pure-Java Desktop Operator &amp; Admin Command Console (JavaFX) over EBSP/2.0 TLS (:9443).
 *
 * <p>Works both locally and remotely from a second laptop (e.g. Windows {@code run.cmd operator-ui auto}):
 * every read and write command travels over a single pinned TLS connection with no local DB access.
 *
 * <p>Tabs:
 * <ol>
 *   <li>Command &amp; Roll-Call: SOP templates, realistic room/zone targeting, Publish / Update / All-Clear / Cancel,
 *       live active alerts and unconfirmed device roll-call ({@code ALERT_STATUS}).</li>
 *   <li>Live SOS Inbox: real-time {@code DEVICE_SOS} reports from ESP32 and JavaFX clients with 1-click Escalate.</li>
 *   <li>Full Admin Console ({@code SYSTEM_ADMIN}): Overview, Users + instant Toggle, RBAC Grants Approve/Revoke,
 *       Devices + Per-Device Enrollment (one-time secret) + Toggle, Append-Only Audit Log with filters.</li>
 * </ol>
 */
public class OperatorApp extends Application {

  private static final String BG_DARK = "#0f172a";
  private static final String PANEL_BG = "#1e293b";
  private static final String TEXT_MAIN = "#f8fafc";
  private static final String TEXT_MUTED = "#94a3b8";

  private record TemplateItem(String code, String category, String priority, String titleVi, String bodyVi) {
    @Override public String toString() {
      return "[" + priority + "] " + code + " — " + titleVi;
    }
  }

  record ZoneItem(int floorNumber, String floorId, String zoneCode, String label) {
    @Override public String toString() {
      return zoneCode + " · " + label;
    }
  }

  /** Label for the {@code null} zone choice (whole floor / building) — never a blank row. */
  static final String ZONE_ALL_LABEL = "— Toàn tầng —";

  /** Pure, headless-testable text for one zoneBox entry; {@code null} means the whole floor. */
  static String formatZoneChoice(ZoneItem z) {
    return z == null ? ZONE_ALL_LABEL : z.toString();
  }

  private static class ZoneChoiceCell extends ListCell<ZoneItem> {
    @Override protected void updateItem(ZoneItem item, boolean empty) {
      super.updateItem(item, empty);
      // A ComboBox ListCell for the null item arrives with empty=false; only truly empty
      // virtual-flow cells (empty=true) stay blank.
      setText(empty ? null : formatZoneChoice(item));
      setStyle(!empty && item == null ? "-fx-font-weight:bold;" : "");
    }
  }

  record AlertSummaryRow(String alertId, String severity, int floor, String zone,
                         Integer scopeFloor, String scopeZone, String message, String ts) {}
  record UnconfirmedRow(String code, String floor, String zone, String label, String state, String received, String attempts) {}
  private record SosRow(String sosId, String at, String deviceCode, int floor, String zoneCode, String zoneLabel, String note) {}
  private record UserRow(String userId, String username, String role, boolean enabled, String createdAt) {}
  private record GrantRow(String grantId, String username, String role, String buildingId, String floor, String scope, String grantedAt) {}
  private record DeviceRow(String deviceId, String deviceCode, String floor, String zone, String label, boolean enabled, boolean online, String enrolledAt) {}
  private record AuditRow(String at, String actor, String action, String scope, String outcome) {}

  private final ExecutorService bg = Executors.newVirtualThreadPerTaskExecutor();
  private volatile OperatorSession session;
  private Timeline poller;

  record LaunchArgs(
      String host, int port, Path truststore, String truststorePassword,
      Path clientKeystore, String clientKeystorePassword,
      String user, String password) {}

  private String initialHost = "127.0.0.1";
  private int initialPort = 9443;
  private Path truststore = Path.of("certs/aegis-truststore.p12");
  private String truststorePassword = "aegis-demo";
  private Path clientKeystore;
  private String clientKeystorePassword;
  private String initialUser = "admin";
  private String initialPass = "";

  // Connection bar
  private TextField hostField, portField, userField;
  private PasswordField passField;
  private Button connectBtn, disconnectBtn;
  private Label connBadge;
  private TabPane tabs;
  private Tab sosTab, adminTab;

  // Command & Roll-call
  private ComboBox<TemplateItem> tplBox;
  private ComboBox<String> floorBox, priorityBox, categoryBox;
  private ComboBox<ZoneItem> zoneBox;
  private TextField titleField, alertIdField;
  private TextArea instructionArea;
  private CheckBox simBox;
  private Label cmdFeedback;
  private Button pubBtn, updBtn, acBtn, cancelBtn, escalateBtn;
  private final AtomicBoolean commandInFlight = new AtomicBoolean(false);
  private final ObservableList<AlertSummaryRow> activeAlerts = FXCollections.observableArrayList();
  private final ObservableList<UnconfirmedRow> unconfirmed = FXCollections.observableArrayList();
  private TableView<AlertSummaryRow> alertTable;
  private TableView<UnconfirmedRow> unconfirmedTable;
  private Label rollCallListLabel;
  private boolean restoringAlertSelection;
  private final Map<String, OperatorSession.AlertScope> publishedScopes = new ConcurrentHashMap<>();
  private Label statTargeted, statReceived, statAcked, statFailed;
  private final List<ZoneItem> allZones = new ArrayList<>();
  private final Map<Integer, String> floorIds = new LinkedHashMap<>();

  // SOS
  private final ObservableList<SosRow> sosRows = FXCollections.observableArrayList();
  private TableView<SosRow> sosTable;

  // Admin
  private Label ovUsers, ovGrants, ovDevices, ovOnline, ovAlerts, ovAudit;
  private final ObservableList<UserRow> usersData = FXCollections.observableArrayList();
  private final ObservableList<GrantRow> grantsData = FXCollections.observableArrayList();
  private final ObservableList<DeviceRow> devicesData = FXCollections.observableArrayList();
  private final ObservableList<AuditRow> auditData = FXCollections.observableArrayList();
  private TableView<UserRow> usersTable;
  private TableView<GrantRow> grantsTable;
  private TableView<DeviceRow> devicesTable;
  private ComboBox<String> grantUserBox, grantFloorBox, enrollFloorBox, enrollZoneBox, auditActionBox, auditOutcomeBox;
  private TextField enrollCodeField;
  private TextField deviceSearchField;
  private ComboBox<String> deviceFloorFilterBox;
  private PauseTransition deviceSearchDebounce;
  private boolean resettingDeviceFilters;
  private CheckBox onlyEnabledBox;
  private Label adminFeedback;
  private Label devicesStatusLabel;
  private final AtomicLong adminRefreshGen = new AtomicLong();
  private final AtomicLong adminDevicesGen = new AtomicLong();
  private final AtomicLong adminAuditGen = new AtomicLong();

  @Override
  public void start(Stage stage) {
    parseArgs(getParameters().getRaw());

    BorderPane root = new BorderPane();
    root.setStyle("-fx-background-color:" + BG_DARK + ";-fx-font-family:'SF Pro Text','Segoe UI',sans-serif;");

    Label banner = new Label("⚠ SIMULATION / TRAINING ONLY — AEGIS-EBS DESKTOP OPERATOR CONSOLE (100% JAVA · EBSP/2.0 TLS) ⚠");
    banner.setStyle("-fx-background-color:#991b1b;-fx-text-fill:white;-fx-font-weight:bold;-fx-padding:8 14;");
    banner.setMaxWidth(Double.MAX_VALUE);

    HBox connBar = buildConnBar();
    VBox top = new VBox(banner, connBar);
    root.setTop(top);

    tabs = new TabPane();
    tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
    Tab cmdTab = new Tab("1. Phát lệnh & Điểm danh", buildCommandTab());
    sosTab = new Tab("2. Báo cáo SOS (0)", buildSosTab());
    adminTab = new Tab("3. Quản trị hệ thống (Admin)", buildAdminTab());
    adminTab.setDisable(true);
    tabs.getTabs().addAll(cmdTab, sosTab, adminTab);
    root.setCenter(tabs);

    poller = new Timeline(new KeyFrame(Duration.seconds(2.5), ev -> pollLive()));
    poller.setCycleCount(Timeline.INDEFINITE);

    stage.setTitle("AEGIS-EBS Operator & Admin Console (JavaFX · TLS)");
    stage.setScene(new Scene(root, 1280, 820));
    stage.setOnCloseRequest(ev -> shutdown());
    stage.show();

    if (!initialPass.isBlank()) connectNow();
  }

  static LaunchArgs parseLaunchArgs(List<String> args, Map<String, String> env) {
    String host = "127.0.0.1";
    int port = 9443;
    Path ts = Path.of("certs/aegis-truststore.p12");
    String tsPass = "aegis-demo";
    Path ck = null;
    String ckPass = null;
    if (env != null) {
      String envKs = env.get(ClientConfig.ENV_CLIENT_KEYSTORE);
      if (envKs != null && !envKs.isBlank()) ck = Path.of(envKs.trim());
      String envKp = env.get(ClientConfig.ENV_CLIENT_KEYPASS);
      if (envKp != null && !envKp.isBlank()) ckPass = envKp;
    }
    String user = "admin";
    String pass = "";
    if (args != null) {
      for (int i = 0; i < args.size() - 1; i++) {
        switch (args.get(i)) {
          case "--host" -> host = args.get(++i);
          case "--port" -> port = Integer.parseInt(args.get(++i));
          case "--truststore" -> ts = Path.of(args.get(++i));
          case "--truststore-password" -> tsPass = args.get(++i);
          case "--client-keystore" -> {
            String v = args.get(++i);
            ck = v.isBlank() ? null : Path.of(v);
          }
          case "--client-keypass", "--client-keystore-password" -> ckPass = args.get(++i);
          case "--user" -> user = args.get(++i);
          case "--password" -> pass = args.get(++i);
          default -> {}
        }
      }
    }
    return new LaunchArgs(host, port, ts, tsPass, ck, ckPass, user, pass);
  }

  private void parseArgs(List<String> args) {
    LaunchArgs parsed = parseLaunchArgs(args, System.getenv());
    initialHost = parsed.host();
    initialPort = parsed.port();
    truststore = parsed.truststore();
    truststorePassword = parsed.truststorePassword();
    clientKeystore = parsed.clientKeystore();
    clientKeystorePassword = parsed.clientKeystorePassword();
    initialUser = parsed.user();
    initialPass = parsed.password();
  }

  private HBox buildConnBar() {
    hostField = styledField(initialHost, 125);
    portField = styledField(Integer.toString(initialPort), 65);
    userField = styledField(initialUser, 100);
    passField = new PasswordField();
    passField.setText(initialPass);
    passField.setPromptText("Mật khẩu");
    passField.setPrefWidth(150);
    passField.setOnAction(e -> connectNow());

    connectBtn = accentBtn("Kết nối TLS", "#2563eb");
    connectBtn.setOnAction(e -> connectNow());
    disconnectBtn = accentBtn("Ngắt kết nối", "#475569");
    disconnectBtn.setDisable(true);
    disconnectBtn.setOnAction(e -> disconnectNow());

    connBadge = new Label("CHƯA KẾT NỐI");
    connBadge.setStyle("-fx-background-color:#334155;-fx-text-fill:#e2e8f0;-fx-padding:4 10;-fx-background-radius:6;-fx-font-weight:bold;");

    Region spacer = new Region();
    HBox.setHgrow(spacer, Priority.ALWAYS);

    HBox bar = new HBox(8,
        fixedLabel("Host:"), hostField, fixedLabel("Port:"), portField,
        fixedLabel("Tài khoản:"), userField, fixedLabel("Mật khẩu:"), passField,
        connectBtn, disconnectBtn, spacer, connBadge);
    bar.setAlignment(Pos.CENTER_LEFT);
    bar.setPadding(new Insets(8, 12, 8, 12));
    bar.setStyle("-fx-background-color:#1e293b;-fx-border-color:#334155;-fx-border-width:0 0 1 0;");
    return bar;
  }

  private SplitPane buildCommandTab() {
    // Left: Publish / Update / All-Clear form
    tplBox = new ComboBox<>();
    tplBox.setMaxWidth(Double.MAX_VALUE);
    tplBox.setPromptText("Chọn mẫu kịch bản thực tế (SOP)...");
    tplBox.setOnAction(e -> {
      TemplateItem t = tplBox.getValue();
      if (t != null) {
        priorityBox.setValue(t.priority());
        categoryBox.setValue(t.category());
        titleField.setText(t.titleVi());
        instructionArea.setText(t.bodyVi());
      }
    });

    floorBox = new ComboBox<>(FXCollections.observableArrayList(
        "ALL", "1", "2", "3", "4", "5", "6", "7", "8", "9", "10"));
    floorBox.setValue("5");
    floorBox.setOnAction(e -> filterZonesForFloor());

    zoneBox = new ComboBox<>();
    zoneBox.setMaxWidth(Double.MAX_VALUE);
    zoneBox.setPromptText("Toàn tầng (để trống) hoặc chọn khu vực...");
    zoneBox.setCellFactory(lv -> new ZoneChoiceCell());
    zoneBox.setButtonCell(new ZoneChoiceCell() {
      @Override protected void updateItem(ZoneItem item, boolean empty) {
        super.updateItem(item, empty);
        // ButtonCell reports empty=true when value is null: still show the explicit label.
        setText(formatZoneChoice(item));
        setStyle(item == null ? "-fx-font-weight:bold;" : "");
      }
    });

    priorityBox = new ComboBox<>(FXCollections.observableArrayList("CRITICAL", "EMERGENCY", "WARNING", "INFO"));
    priorityBox.setValue("CRITICAL");
    categoryBox = new ComboBox<>(FXCollections.observableArrayList(
        "FIRE", "FIRE_DRILL", "GAS_LEAK", "SECURITY", "MEDICAL",
        "POWER_OUTAGE", "NETWORK_OUTAGE", "WATER_LEAK", "MAINTENANCE", "ALL_CLEAR"));
    categoryBox.setValue("FIRE");

    titleField = styledField("CẢNH BÁO CHÁY — SƠ TÁN KHẨN CẤP", 320);
    instructionArea = new TextArea("Di chuyển ngay theo cầu thang bộ gần nhất, không dùng thang máy. (MÔ PHỎNG)");
    instructionArea.setWrapText(true);
    instructionArea.setPrefRowCount(4);
    simBox = noMnemonicCheckBox("Chế độ diễn tập (SIMULATION / CAP Exercise)");
    simBox.setSelected(true);
    simBox.setStyle("-fx-text-fill:" + TEXT_MAIN + ";");

    alertIdField = styledField("", 320);
    alertIdField.setPromptText("Tự điền sau khi phát hoặc chọn từ bảng bên phải");

    pubBtn = accentBtn("Phát cảnh báo (PUBLISH)", "#dc2626");
    pubBtn.setOnAction(e -> doPublish());
    updBtn = accentBtn("Cập nhật (UPDATE)", "#d97706");
    updBtn.setOnAction(e -> doUpdate());
    acBtn = accentBtn("Báo an toàn (ALL-CLEAR)", "#16a34a");
    acBtn.setOnAction(e -> doAllClear());
    cancelBtn = accentBtn("Hủy (CANCEL)", "#475569");
    cancelBtn.setOnAction(e -> doCancel());

    cmdFeedback = new Label("Đăng nhập Operator (admin / secops / floor7) để phát lệnh qua TLS.");
    cmdFeedback.setWrapText(true);
    cmdFeedback.setStyle("-fx-text-fill:#93c5fd;-fx-padding:6 0;");

    GridPane grid = new GridPane();
    grid.setHgap(10);
    grid.setVgap(8);
    grid.add(muted("Mẫu SOP:"), 0, 0); grid.add(tplBox, 1, 0, 3, 1);
    grid.add(muted("Tầng:"), 0, 1); grid.add(floorBox, 1, 1);
    grid.add(muted("Khu vực:"), 2, 1); grid.add(zoneBox, 3, 1);
    grid.add(muted("Ưu tiên:"), 0, 2); grid.add(priorityBox, 1, 2);
    grid.add(muted("Loại:"), 2, 2); grid.add(categoryBox, 3, 2);
    grid.add(muted("Tiêu đề:"), 0, 3); grid.add(titleField, 1, 3, 3, 1);
    grid.add(muted("Hướng dẫn:"), 0, 4); grid.add(instructionArea, 1, 4, 3, 1);
    grid.add(muted("Alert ID:"), 0, 5); grid.add(alertIdField, 1, 5, 3, 1);
    grid.add(simBox, 1, 6, 3, 1);

    HBox actions1 = new HBox(8, pubBtn, updBtn);
    HBox actions2 = new HBox(8, acBtn, cancelBtn);
    VBox left = card("Phát & Điều hành cảnh báo (EBSP/2.0 TLS)", grid, actions1, actions2, cmdFeedback);
    left.setPrefWidth(540);

    // Right: Active alerts + Roll-Call (ALERT_STATUS)
    alertTable = new TableView<>(activeAlerts);
    alertTable.setPrefHeight(200);
    alertTable.getColumns().setAll(List.of(
        col("Alert ID", 130, r -> r.alertId()),
        col("Mức", 80, r -> r.severity()),
        col("Tầng", 50, r -> r.scopeFloor() == null ? "ALL" : Integer.toString(r.scopeFloor())),
        col("Zone", 70, r -> r.scopeZone() == null ? "—" : r.scopeZone()),
        col("Nội dung / Trạng thái", 280, r -> r.message())));
    alertTable.getSelectionModel().selectedItemProperty().addListener((obs, o, row) -> {
      if (row != null && !restoringAlertSelection) {
        alertIdField.setText(row.alertId());
        refreshRollCall(row.alertId());
      }
    });

    statTargeted = statBox("Mục tiêu", "0", "#334155");
    statReceived = statBox("Máy đã nhận", "0", "#1d4ed8");
    statAcked = statBox("Người xác nhận", "0", "#15803d");
    statFailed = statBox("Thất bại", "0", "#b91c1c");
    Button rcRefresh = accentBtn("Làm mới điểm danh", "#0284c7");
    rcRefresh.setOnAction(e -> {
      String id = alertIdField.getText().trim();
      if (!id.isEmpty()) refreshRollCall(id);
    });
    HBox statsBar = new HBox(8, statTargeted, statReceived, statAcked, statFailed, rcRefresh);
    statsBar.setAlignment(Pos.CENTER_LEFT);
    statsBar.setMinHeight(Region.USE_PREF_SIZE);
    statsBar.setPadding(new Insets(4, 0, 4, 0));
    VBox.setVgrow(statsBar, Priority.NEVER);

    rollCallListLabel = muted(rollCallHeading("ACTIVE"));
    rollCallListLabel.setMinHeight(Region.USE_PREF_SIZE);
    unconfirmedTable = new TableView<>(unconfirmed);
    unconfirmedTable.setPlaceholder(new Label("Tất cả thiết bị đã xác nhận hoặc chưa chọn cảnh báo."));
    unconfirmedTable.getColumns().setAll(List.of(
        col("Thiết bị", 140, UnconfirmedRow::code),
        col("Tầng", 50, UnconfirmedRow::floor),
        col("Zone", 65, UnconfirmedRow::zone),
        col("Phòng / Khu vực", 180, UnconfirmedRow::label),
        col("Trạng thái", 110, UnconfirmedRow::state),
        col("Máy nhận", 80, UnconfirmedRow::received),
        col("Lần gửi", 60, UnconfirmedRow::attempts)));
    VBox.setVgrow(unconfirmedTable, Priority.ALWAYS);

    VBox right = card("Cảnh báo đang hiệu lực & Điểm danh an toàn (ALERT_STATUS)",
        alertTable, statsBar, rollCallListLabel, unconfirmedTable);

    SplitPane split = new SplitPane(left, right);
    split.setDividerPositions(0.44);
    split.setStyle("-fx-background-color:" + BG_DARK + ";");
    return split;
  }

  private VBox buildSosTab() {
    sosTable = new TableView<>(sosRows);
    sosTable.setPlaceholder(new Label("Chưa có báo cáo SOS nào từ ESP32 hoặc máy trạm JavaFX."));
    sosTable.getColumns().setAll(List.of(
        col("Thời gian (UTC)", 170, SosRow::at),
        col("Thiết bị", 150, SosRow::deviceCode),
        col("Tầng", 60, r -> Integer.toString(r.floor())),
        col("Zone", 80, SosRow::zoneCode),
        col("Phòng / Khu vực", 240, SosRow::zoneLabel),
        col("Ghi chú sự cố", 360, SosRow::note)));
    VBox.setVgrow(sosTable, Priority.ALWAYS);

    escalateBtn = accentBtn("⚡ Xác minh & Phát cảnh báo ngay (Escalate 1 chạm)", "#dc2626");
    escalateBtn.setOnAction(e -> {
      if (commandInFlight.get()) return;
      SosRow sel = sosTable.getSelectionModel().getSelectedItem();
      if (sel == null && !sosRows.isEmpty()) sel = sosRows.get(0);
      if (sel == null) return;
      escalateBtn.setDisable(true);
      try {
        floorBox.setValue(Integer.toString(sel.floor()));
        filterZonesForFloor();
        for (ZoneItem z : zoneBox.getItems()) {
          if (z != null && z.zoneCode().equals(sel.zoneCode())) { zoneBox.setValue(z); break; }
        }
        priorityBox.setValue("CRITICAL");
        categoryBox.setValue("FIRE");
        titleField.setText("KHẨN CẤP TỪ SOS — " + sel.zoneCode() + " (" + sel.zoneLabel() + ")");
        String noteText = sel.note() == null || sel.note().isBlank()
            ? "Nhận tín hiệu SOS từ " + sel.deviceCode()
            : "Báo cáo SOS (" + sel.deviceCode() + "): " + sel.note();
        instructionArea.setText(noteText + ". Lập tức kiểm tra và sơ tán theo cầu thang bộ gần nhất! (MÔ PHỎNG)");
        tabs.getSelectionModel().select(0);
        setFeedback(cmdFeedback, "Đã nạp vị trí SOS (" + sel.zoneCode() + ") vào form — kiểm tra và bấm Phát cảnh báo.", "#fbbf24");
      } finally {
        if (!commandInFlight.get()) escalateBtn.setDisable(false);
      }
    });

    Button refreshBtn = accentBtn("Làm mới SOS", "#0284c7");
    refreshBtn.setOnAction(e -> pollLive());

    HBox bar = new HBox(10, escalateBtn, refreshBtn);
    VBox box = card("Báo cáo SOS thời gian thực từ thiết bị hành lang (ESP32) & máy nhân viên (JavaFX)", bar, sosTable);
    box.setPadding(new Insets(12));
    return box;
  }

  private ScrollPane buildAdminTab() {
    ovUsers = statBox("Users", "–", "#334155");
    ovGrants = statBox("Grants", "–", "#334155");
    ovDevices = statBox("Devices bật/tổng", "–", "#334155");
    ovOnline = statBox("Online", "–", "#15803d");
    ovAlerts = statBox("Alerts hoạt động", "–", "#b91c1c");
    ovAudit = statBox("Audit", "–", "#334155");
    Button refreshAll = accentBtn("Làm mới toàn bộ Admin", "#0284c7");
    refreshAll.setOnAction(e -> refreshAdminAll(true));
    adminFeedback = new Label("Chỉ SYSTEM_ADMIN truy cập được (xác thực qua EBSP/2.0 TLS).");
    adminFeedback.setStyle("-fx-text-fill:#93c5fd;");
    adminFeedback.setWrapText(true);
    HBox ovBar = new HBox(8, ovUsers, ovGrants, ovDevices, ovOnline, ovAlerts, ovAudit, refreshAll);
    ovBar.setAlignment(Pos.CENTER_LEFT);
    ovBar.setMinHeight(Region.USE_PREF_SIZE);
    ovBar.setPadding(new Insets(4, 0, 4, 0));
    VBox.setVgrow(ovBar, Priority.NEVER);

    // Users & Grants
    usersTable = new TableView<>(usersData);
    usersTable.setPrefHeight(160);
    usersTable.getColumns().setAll(List.of(
        col("Username", 120, UserRow::username),
        col("Role", 150, UserRow::role),
        col("Trạng thái", 95, r -> r.enabled() ? "ĐANG BẬT" : "ĐÃ KHÓA"),
        col("Tạo lúc", 180, UserRow::createdAt)));
    Button toggleUserBtn = accentBtn("Khóa / Mở tài khoản đang chọn", "#d97706");
    toggleUserBtn.setOnAction(e -> doToggleUser());

    grantUserBox = new ComboBox<>(FXCollections.observableArrayList("floor7", "secops"));
    grantUserBox.setEditable(true);
    grantUserBox.setValue("floor7");
    grantFloorBox = new ComboBox<>(FXCollections.observableArrayList(
        "(Toàn tòa nhà)", "1", "2", "3", "4", "5", "6", "7", "8", "9", "10"));
    grantFloorBox.setValue("5");
    Button approveGrantBtn = accentBtn("Cấp quyền PUBLISH", "#16a34a");
    approveGrantBtn.setOnAction(e -> doApproveGrant());
    Button revokeGrantBtn = accentBtn("Thu hồi grant đang chọn", "#dc2626");
    revokeGrantBtn.setOnAction(e -> doRevokeGrant());

    grantsTable = new TableView<>(grantsData);
    grantsTable.setPrefHeight(160);
    grantsTable.getColumns().setAll(List.of(
        col("Username", 100, GrantRow::username),
        col("Role", 140, GrantRow::role),
        col("Building", 110, GrantRow::buildingId),
        col("Tầng", 80, GrantRow::floor),
        col("Scope", 75, GrantRow::scope),
        col("Cấp lúc", 170, GrantRow::grantedAt)));

    // Devices & Enrollment
    enrollCodeField = styledField("DEV-A-F05-A-15", 160);
    enrollFloorBox = new ComboBox<>(FXCollections.observableArrayList("1", "2", "3", "4", "5", "6", "7", "8", "9", "10"));
    enrollFloorBox.setValue("5");
    enrollZoneBox = new ComboBox<>(FXCollections.observableArrayList("A", "B", "C", "D"));
    enrollZoneBox.setValue("A");
    Button enrollBtn = accentBtn("+ Đăng ký thiết bị mới (cấp mật khẩu riêng)", "#16a34a");
    enrollBtn.setOnAction(e -> doEnrollDevice());
    Button toggleDevBtn = accentBtn("Bật / Khóa thiết bị đang chọn", "#d97706");
    toggleDevBtn.setOnAction(e -> doToggleDevice());
    onlyEnabledBox = noMnemonicCheckBox("Chỉ hiện thiết bị đang bật");
    onlyEnabledBox.setSelected(true);
    onlyEnabledBox.setStyle("-fx-text-fill:" + TEXT_MAIN + ";");
    onlyEnabledBox.setMinWidth(Region.USE_PREF_SIZE);
    onlyEnabledBox.setOnAction(e -> refreshAdminDevices());

    deviceSearchField = styledField("", 220);
    deviceSearchField.setPromptText("Tìm mã thiết bị / khu...");
    deviceFloorFilterBox = new ComboBox<>(FXCollections.observableArrayList(deviceFloorFilterChoices()));
    deviceFloorFilterBox.setValue(DEVICE_FLOOR_ALL_LABEL);
    Button searchDevBtn = accentBtn("Lọc thiết bị", "#0284c7");
    Button clearDevFilterBtn = accentBtn("Xóa lọc", "#475569");

    deviceSearchDebounce = new PauseTransition(Duration.millis(220));
    deviceSearchDebounce.setOnFinished(e -> refreshAdminDevices());
    deviceSearchField.textProperty().addListener((obs, oldVal, newVal) -> {
      if (!resettingDeviceFilters) deviceSearchDebounce.playFromStart();
    });
    deviceSearchField.setOnAction(e -> {
      deviceSearchDebounce.stop();
      refreshAdminDevices();
    });
    deviceFloorFilterBox.setOnAction(e -> {
      if (!resettingDeviceFilters) {
        deviceSearchDebounce.stop();
        refreshAdminDevices();
      }
    });
    searchDevBtn.setOnAction(e -> {
      deviceSearchDebounce.stop();
      refreshAdminDevices();
    });
    clearDevFilterBtn.setOnAction(e -> {
      resettingDeviceFilters = true;
      try {
        deviceSearchDebounce.stop();
        deviceSearchField.clear();
        deviceFloorFilterBox.setValue(DEVICE_FLOOR_ALL_LABEL);
      } finally {
        resettingDeviceFilters = false;
      }
      refreshAdminDevices();
    });

    HBox enrollRow = new HBox(8,
        fixedLabel("Mã mới:"), enrollCodeField, fixedLabel("Tầng:"), enrollFloorBox,
        fixedLabel("Zone:"), enrollZoneBox, enrollBtn, toggleDevBtn);
    enrollRow.setAlignment(Pos.CENTER_LEFT);

    HBox deviceFilterRow = new HBox(8,
        fixedLabel("Tìm kiếm:"), deviceSearchField, fixedLabel("Lọc tầng:"), deviceFloorFilterBox,
        onlyEnabledBox, searchDevBtn, clearDevFilterBtn);
    deviceFilterRow.setAlignment(Pos.CENTER_LEFT);

    devicesStatusLabel = muted("");
    devicesStatusLabel.setWrapText(true);

    devicesTable = new TableView<>(devicesData);
    devicesTable.setPrefHeight(190);
    devicesTable.setPlaceholder(new Label("Không có thiết bị nào khớp bộ lọc."));
    devicesTable.getColumns().setAll(List.of(
        col("Device Code", 145, DeviceRow::deviceCode),
        col("Tầng", 50, DeviceRow::floor),
        col("Zone", 65, DeviceRow::zone),
        col("Phòng / Khu vực", 220, DeviceRow::label),
        col("Trạng thái", 95, r -> r.enabled() ? "ĐANG BẬT" : "ĐÃ KHÓA"),
        col("Kết nối", 85, r -> r.online() ? "ONLINE" : "offline"),
        col("Đăng ký lúc", 170, DeviceRow::enrolledAt)));

    // Audit Log
    auditActionBox = new ComboBox<>(FXCollections.observableArrayList(
        "ALL", "PUBLISH", "UPDATE", "CANCEL", "ACK_RECEIVED", "ACK_USER", "DEVICE_SOS",
        "DEVICE_ENROLLED", "DEVICE_DISABLED", "USER_DISABLED", "OPERATOR_GRANT_APPROVED", "OPERATOR_GRANT_REVOKED"));
    auditActionBox.setValue("ALL");
    auditOutcomeBox = new ComboBox<>(FXCollections.observableArrayList("ALL", "OK", "FORBIDDEN", "DENIED", "FAILED", "DUPLICATE"));
    auditOutcomeBox.setValue("ALL");
    Button auditRefreshBtn = accentBtn("Lọc nhật ký", "#0284c7");
    auditRefreshBtn.setOnAction(e -> refreshAdminAudit());

    TableView<AuditRow> auditTable = new TableView<>(auditData);
    auditTable.setPrefHeight(200);
    auditTable.getColumns().setAll(List.of(
        col("Thời gian", 180, AuditRow::at),
        col("Tác nhân", 150, AuditRow::actor),
        col("Hành động", 180, AuditRow::action),
        col("Phạm vi", 200, AuditRow::scope),
        col("Kết quả", 95, AuditRow::outcome)));

    VBox content = new VBox(12,
        card("Tổng quan hệ thống (ADMIN_QUERY qua TLS)", ovBar, adminFeedback),
        card("Người dùng & Phân quyền RBAC",
            new HBox(8, toggleUserBtn), usersTable,
            new HBox(8, muted("User:"), grantUserBox, muted("Tầng:"), grantFloorBox, approveGrantBtn, revokeGrantBtn),
            grantsTable),
        card("Quản lý & Cấp phát thiết bị (Per-device Argon2id Secret)",
            enrollRow,
            deviceFilterRow,
            devicesStatusLabel,
            devicesTable),
        card("Nhật ký kiểm toán bất biến (Append-Only Audit)",
            new HBox(8, muted("Action:"), auditActionBox, muted("Outcome:"), auditOutcomeBox, auditRefreshBtn),
            auditTable));
    content.setPadding(new Insets(12));
    content.setStyle("-fx-background-color:" + BG_DARK + ";");

    ScrollPane scroll = new ScrollPane(content);
    scroll.setFitToWidth(true);
    scroll.setStyle("-fx-background:" + BG_DARK + ";-fx-background-color:" + BG_DARK + ";");
    return scroll;
  }

  // ---- Actions (background virtual threads -> Platform.runLater) -------------

  private void connectNow() {
    String h = hostField.getText().trim();
    int p;
    try { p = Integer.parseInt(portField.getText().trim()); }
    catch (NumberFormatException e) { setFeedback(cmdFeedback, "Port không hợp lệ", "#f87171"); return; }
    String u = userField.getText().trim();
    String pw = passField.getText();
    if (u.isEmpty() || pw.isEmpty()) {
      setFeedback(cmdFeedback, "Nhập tài khoản và mật khẩu trước khi kết nối.", "#f87171");
      return;
    }
    connectBtn.setDisable(true);
    connBadge.setText("ĐANG KẾT NỐI...");
    bg.execute(() -> {
      try {
        OperatorSession s = OperatorSession.connect(
            h, p, truststore, truststorePassword, clientKeystore, clientKeystorePassword, u, pw);
        OperatorSession old = session;
        session = s;
        s.setDisconnectListener((reason, cause) ->
            Platform.runLater(() -> handleUnexpectedDisconnect(s, reason)));
        if (old != null) old.close();
        JsonNode tplRes = s.listTemplates();
        Platform.runLater(() -> {
          connBadge.setText("TLS ONLINE · " + s.username() + " (" + s.role() + ") @ " + s.host() + ":" + s.port());
          connBadge.setStyle("-fx-background-color:#15803d;-fx-text-fill:white;-fx-padding:4 10;-fx-background-radius:6;-fx-font-weight:bold;");
          connectBtn.setDisable(false);
          disconnectBtn.setDisable(false);
          adminTab.setDisable(!s.isAdmin());
          loadTemplatesAndZones(tplRes);
          setFeedback(cmdFeedback, "Kết nối TLS thành công (" + s.role() + ")"
              + (s.discoveryNote().isEmpty() ? "" : " · " + s.discoveryNote()), "#4ade80");
          poller.play();
          pollLive();
          if (s.isAdmin()) refreshAdminAll(true);
        });
      } catch (Exception ex) {
        Platform.runLater(() -> {
          connectBtn.setDisable(false);
          connBadge.setText("KẾT NỐI THẤT BẠI");
          connBadge.setStyle("-fx-background-color:#b91c1c;-fx-text-fill:white;-fx-padding:4 10;-fx-background-radius:6;-fx-font-weight:bold;");
          setFeedback(cmdFeedback, "Lỗi: " + ex.getMessage(), "#f87171");
        });
      }
    });
  }

  private void handleUnexpectedDisconnect(OperatorSession dropped, String reason) {
    if (session != dropped) return;
    poller.stop();
    session = null;
    commandInFlight.set(false);
    setCommandButtonsDisabled(false);
    connectBtn.setDisable(false);
    disconnectBtn.setDisable(true);
    adminTab.setDisable(true);
    connBadge.setText("MẤT KẾT NỐI (Disconnected)");
    connBadge.setStyle("-fx-background-color:#b91c1c;-fx-text-fill:white;-fx-padding:4 10;-fx-background-radius:6;-fx-font-weight:bold;");
    setFeedback(cmdFeedback, "Mất kết nối TLS tới máy chủ"
        + (reason == null || reason.isBlank() ? "" : ": " + reason)
        + " — vui lòng kết nối lại.", "#f87171");
  }

  private void disconnectNow() {
    poller.stop();
    if (deviceSearchDebounce != null) deviceSearchDebounce.stop();
    OperatorSession s = session;
    session = null;
    if (s != null) s.close();
    commandInFlight.set(false);
    setCommandButtonsDisabled(false);
    disconnectBtn.setDisable(true);
    adminTab.setDisable(true);
    connBadge.setText("ĐÃ NGẮT KẾT NỐI");
    connBadge.setStyle("-fx-background-color:#334155;-fx-text-fill:#e2e8f0;-fx-padding:4 10;-fx-background-radius:6;-fx-font-weight:bold;");
  }

  private void setCommandButtonsDisabled(boolean disabled) {
    if (pubBtn != null) pubBtn.setDisable(disabled);
    if (updBtn != null) updBtn.setDisable(disabled);
    if (acBtn != null) acBtn.setDisable(disabled);
    if (cancelBtn != null) cancelBtn.setDisable(disabled);
    if (escalateBtn != null) escalateBtn.setDisable(disabled);
  }

  private void loadTemplatesAndZones(JsonNode res) {
    List<TemplateItem> tpls = new ArrayList<>();
    for (JsonNode t : res.path("templates")) {
      tpls.add(new TemplateItem(t.path("code").asText(), t.path("category").asText(),
          t.path("priority").asText(), t.path("titleVi").asText(), t.path("bodyVi").asText()));
    }
    tplBox.setItems(FXCollections.observableArrayList(tpls));
    allZones.clear();
    floorIds.clear();
    for (JsonNode z : res.path("zones")) {
      int f = z.path("floorNumber").asInt();
      String fid = z.path("floorId").asText();
      floorIds.putIfAbsent(f, fid);
      allZones.add(new ZoneItem(f, fid, z.path("zoneCode").asText(), z.path("label").asText()));
    }
    filterZonesForFloor();
  }

  private void filterZonesForFloor() {
    String fv = floorBox.getValue();
    List<ZoneItem> list = new ArrayList<>();
    list.add(null); // whole floor / building
    if (fv != null && !"ALL".equals(fv)) {
      int f = Integer.parseInt(fv);
      for (ZoneItem z : allZones) if (z.floorNumber() == f) list.add(z);
    }
    zoneBox.setItems(FXCollections.observableArrayList(list));
    zoneBox.setValue(null);
  }

  private Integer selectedFloor() {
    String v = floorBox.getValue();
    return (v == null || "ALL".equals(v)) ? null : Integer.parseInt(v);
  }

  private String selectedZoneLetter() {
    ZoneItem z = zoneBox.getValue();
    if (z == null) return null;
    String code = z.zoneCode();
    return code.contains("-") ? code.substring(code.lastIndexOf('-') + 1) : code;
  }

  private void doPublish() {
    OperatorSession s = session;
    if (s == null) { setFeedback(cmdFeedback, "Hãy kết nối trước.", "#f87171"); return; }
    if (!commandInFlight.compareAndSet(false, true)) return;
    Integer floor = selectedFloor();
    String zone = selectedZoneLetter();
    String cat = categoryBox.getValue(), pri = priorityBox.getValue();
    String title = titleField.getText().trim(), text = instructionArea.getText().trim();
    boolean sim = simBox.isSelected();
    setCommandButtonsDisabled(true);
    bg.execute(() -> {
      try {
        JsonNode r = s.publish(floor, zone, cat, pri, title, text, sim, null);
        Platform.runLater(() -> {
          if (r.path("ok").asBoolean(false)) {
            String id = r.path("alertId").asText();
            publishedScopes.put(id, new OperatorSession.AlertScope(floor, zone));
            alertIdField.setText(id);
            setFeedback(cmdFeedback, "ĐÃ PHÁT THÀNH CÔNG · alertId=" + id + " · mục tiêu="
                + r.path("deliveryCount").asInt(), "#4ade80");
            pollLive();
            refreshRollCall(id);
          } else {
            setFeedback(cmdFeedback, "BỊ TỪ CHỐI [" + r.path("code").asText() + "]: "
                + r.path("message").asText(), "#f87171");
          }
        });
      } catch (Exception ex) {
        Platform.runLater(() -> setFeedback(cmdFeedback, "Lỗi phát lệnh: " + ex.getMessage(), "#f87171"));
      } finally {
        Platform.runLater(() -> {
          commandInFlight.set(false);
          setCommandButtonsDisabled(false);
        });
      }
    });
  }

  private void doUpdate() {
    OperatorSession s = session;
    String id = alertIdField.getText().trim();
    if (s == null || id.isEmpty()) { setFeedback(cmdFeedback, "Cần kết nối và có Alert ID.", "#f87171"); return; }
    if (!commandInFlight.compareAndSet(false, true)) return;
    String title = titleField.getText().trim(), text = instructionArea.getText().trim();
    setCommandButtonsDisabled(true);
    bg.execute(() -> {
      try {
        JsonNode r = s.update(id, title, text);
        Platform.runLater(() -> {
          if (r.path("ok").asBoolean(false)) {
            setFeedback(cmdFeedback, "ĐÃ CẬP NHẬT rev " + r.path("revision").asInt() + " · alertId=" + id, "#fbbf24");
            pollLive();
          } else {
            setFeedback(cmdFeedback, "LỖI [" + r.path("code").asText() + "]: " + r.path("message").asText(), "#f87171");
          }
        });
      } catch (Exception ex) {
        Platform.runLater(() -> setFeedback(cmdFeedback, "Lỗi cập nhật: " + ex.getMessage(), "#f87171"));
      } finally {
        Platform.runLater(() -> {
          commandInFlight.set(false);
          setCommandButtonsDisabled(false);
        });
      }
    });
  }

  private void doAllClear() {
    OperatorSession s = session;
    if (s == null) { setFeedback(cmdFeedback, "Hãy kết nối trước.", "#f87171"); return; }
    if (!commandInFlight.compareAndSet(false, true)) return;
    String id = alertIdField.getText().trim();
    Integer formFloor = selectedFloor();
    String formZone = selectedZoneLetter();
    List<AlertSummaryRow> activeSnap = List.copyOf(activeAlerts);
    setCommandButtonsDisabled(true);
    bg.execute(() -> {
      try {
        JsonNode statusBeforeCancel = null;
        if (!id.isEmpty() && findIndexById(activeSnap, AlertSummaryRow::alertId, id) < 0
            && !publishedScopes.containsKey(id)) {
          try { statusBeforeCancel = s.alertStatus(id); } catch (Exception ignored) {}
        }
        OperatorSession.AlertScope scope = resolveAllClearScope(
            id, activeSnap, publishedScopes, statusBeforeCancel, formFloor, formZone);
        JsonNode r = s.allClear(id.isEmpty() ? null : id, scope.floorNumber(), scope.zoneCode(),
            true, "ALL-CLEAR from OperatorApp");
        Platform.runLater(() -> {
          if (r.path("ok").asBoolean(false)) {
            String acId = r.path("allClearAlertId").asText("");
            if (!acId.isEmpty()) {
              publishedScopes.put(acId, scope);
              alertIdField.setText(acId);
            }
            String scopeDesc = scope.floorNumber() == null ? "Toàn tòa nhà"
                : ("Tầng " + scope.floorNumber() + (scope.zoneCode() == null ? "" : " · " + scope.zoneCode()));
            setFeedback(cmdFeedback, "ĐÃ PHÁT BÁO AN TOÀN (ALL-CLEAR · " + scopeDesc + ") · hủy="
                + r.path("cancelledAlertId").asText("—")
                + " · tin mới=" + acId + " (tự hết hạn 10 phút)", "#4ade80");
            pollLive();
          } else {
            setFeedback(cmdFeedback, "LỖI [" + r.path("code").asText() + "]: " + r.path("message").asText(), "#f87171");
          }
        });
      } catch (Exception ex) {
        Platform.runLater(() -> setFeedback(cmdFeedback, "Lỗi All-Clear: " + ex.getMessage(), "#f87171"));
      } finally {
        Platform.runLater(() -> {
          commandInFlight.set(false);
          setCommandButtonsDisabled(false);
        });
      }
    });
  }

  private void doCancel() {
    OperatorSession s = session;
    String id = alertIdField.getText().trim();
    if (s == null || id.isEmpty()) { setFeedback(cmdFeedback, "Cần kết nối và có Alert ID.", "#f87171"); return; }
    if (!commandInFlight.compareAndSet(false, true)) return;
    setCommandButtonsDisabled(true);
    bg.execute(() -> {
      try {
        JsonNode r = s.cancel(id, "Cancelled via JavaFX OperatorApp");
        Platform.runLater(() -> {
          if (r.path("ok").asBoolean(false)) {
            setFeedback(cmdFeedback, "ĐÃ HỦY cảnh báo " + id, "#93c5fd");
            pollLive();
            refreshRollCall(id);
          } else {
            setFeedback(cmdFeedback, "LỖI [" + r.path("code").asText() + "]: " + r.path("message").asText(), "#f87171");
          }
        });
      } catch (Exception ex) {
        Platform.runLater(() -> setFeedback(cmdFeedback, "Lỗi hủy: " + ex.getMessage(), "#f87171"));
      } finally {
        Platform.runLater(() -> {
          commandInFlight.set(false);
          setCommandButtonsDisabled(false);
        });
      }
    });
  }

  private void pollLive() {
    OperatorSession s = session;
    if (s == null || !s.isOpen()) return;
    String curAlertId = alertIdField.getText().trim();
    bg.execute(() -> {
      try {
        JsonNode snap = s.statusSnapshot();
        JsonNode status = curAlertId.isEmpty() ? null : s.alertStatus(curAlertId);
        Platform.runLater(() -> {
          if (snap.has("activeAlerts")) {
            AlertSummaryRow prevAlert = alertTable.getSelectionModel().getSelectedItem();
            String prevAlertId = prevAlert == null ? null : prevAlert.alertId();
            List<AlertSummaryRow> rows = new ArrayList<>();
            for (JsonNode a : snap.path("activeAlerts")) {
              int anchorFloor = a.path("floorNumber").asInt(0);
              String anchorZone = a.path("zoneCode").asText("");
              Integer scopeFloor;
              String scopeZone;
              if (a.has("scopeFloorNumber")) {
                int sf = a.path("scopeFloorNumber").asInt(0);
                scopeFloor = sf > 0 ? sf : null;
                String sz = a.path("scopeZoneCode").asText("");
                scopeZone = (scopeFloor != null && !sz.isBlank()) ? sz : null;
              } else {
                scopeFloor = anchorFloor > 0 ? anchorFloor : null;
                scopeZone = (scopeFloor != null && !anchorZone.isBlank()) ? anchorZone : null;
              }
              rows.add(new AlertSummaryRow(a.path("alertId").asText(), a.path("severity").asText(),
                  anchorFloor, anchorZone, scopeFloor, scopeZone,
                  a.path("message").asText(), a.path("ts").asText()));
            }
            restoringAlertSelection = true;
            try {
              activeAlerts.setAll(rows);
              int idx = findIndexById(activeAlerts, AlertSummaryRow::alertId, prevAlertId);
              if (idx >= 0) alertTable.getSelectionModel().select(idx);
            } finally {
              restoringAlertSelection = false;
            }
          }
          if (snap.has("sosReports")) {
            SosRow prevSos = sosTable.getSelectionModel().getSelectedItem();
            String prevSosId = prevSos == null ? null : prevSos.sosId();
            List<SosRow> srows = new ArrayList<>();
            for (JsonNode r : snap.path("sosReports")) {
              srows.add(new SosRow(r.path("sosId").asText(), r.path("at").asText(),
                  r.path("deviceCode").asText(), r.path("floorNumber").asInt(),
                  r.path("zoneCode").asText(), r.path("zoneLabel").asText(), r.path("note").asText("")));
            }
            sosRows.setAll(srows);
            int idx = findIndexById(sosRows, SosRow::sosId, prevSosId);
            if (idx >= 0) sosTable.getSelectionModel().select(idx);
            sosTab.setText("2. Báo cáo SOS (" + srows.size() + ")");
          }
          if (status != null && status.path("ok").asBoolean(false)) applyRollCall(status);
        });
      } catch (Exception ignored) {
        // transient poll error; unexpected socket closure is handled by DisconnectListener
      }
    });
  }

  private void refreshRollCall(String alertId) {
    OperatorSession s = session;
    if (s == null || !s.isOpen()) return;
    bg.execute(() -> {
      try {
        JsonNode st = s.alertStatus(alertId);
        if (st.path("ok").asBoolean(false)) Platform.runLater(() -> applyRollCall(st));
      } catch (Exception ignored) {}
    });
  }

  private void applyRollCall(JsonNode st) {
    statTargeted.setText("Mục tiêu\n" + st.path("targeted").asInt());
    statReceived.setText("Máy đã nhận\n" + st.path("received").asInt());
    statAcked.setText("Người xác nhận\n" + st.path("userAcked").asInt());
    statFailed.setText("Thất bại\n" + st.path("failed").asInt());
    String alertState = st.path("state").asText("ACTIVE");
    rollCallListLabel.setText(rollCallHeading(alertState));
    boolean ended = "CANCELLED".equalsIgnoreCase(alertState) || "EXPIRED".equalsIgnoreCase(alertState);
    unconfirmedTable.setPlaceholder(new Label(ended
        ? "Cảnh báo đã kết thúc (" + alertState + ") — không còn thiết bị chờ xác nhận."
        : "Tất cả thiết bị đã xác nhận hoặc chưa chọn cảnh báo."));
    unconfirmed.setAll(extractRollCallRows(st));
  }

  // ---- Pure, headless-testable state helpers ---------------------------------

  static <T> int findIndexById(List<T> items, Function<T, String> idExtractor, String targetId) {
    if (items == null || targetId == null || targetId.isBlank()) return -1;
    for (int i = 0; i < items.size(); i++) {
      if (targetId.equals(idExtractor.apply(items.get(i)))) return i;
    }
    return -1;
  }

  static OperatorSession.AlertScope resolveAllClearScope(
      String alertId,
      List<AlertSummaryRow> active,
      Map<String, OperatorSession.AlertScope> published,
      JsonNode alertStatus,
      Integer formFloor,
      String formZone) {
    if (alertId != null && !alertId.isBlank()) {
      int idx = findIndexById(active, AlertSummaryRow::alertId, alertId);
      if (idx >= 0) {
        AlertSummaryRow row = active.get(idx);
        return new OperatorSession.AlertScope(row.scopeFloor(), row.scopeZone());
      }
      if (published != null && published.containsKey(alertId)) {
        return published.get(alertId);
      }
      Optional<OperatorSession.AlertScope> fromStatus = OperatorSession.scopeFromAlertStatus(alertStatus);
      if (fromStatus.isPresent()) return fromStatus.get();
    }
    return new OperatorSession.AlertScope(formFloor, formFloor == null ? null : formZone);
  }

  static String rollCallHeading(String alertState) {
    if ("CANCELLED".equalsIgnoreCase(alertState)) {
      return "Cảnh báo đã HỦY (CANCELLED) — không còn thiết bị chờ xác nhận:";
    }
    if ("EXPIRED".equalsIgnoreCase(alertState)) {
      return "Cảnh báo đã HẾT HẠN (EXPIRED) — không còn thiết bị chờ xác nhận:";
    }
    return "Danh sách thiết bị CHƯA bấm Xác nhận an toàn (ACK_USER):";
  }

  static List<UnconfirmedRow> extractRollCallRows(JsonNode st) {
    List<UnconfirmedRow> list = new ArrayList<>();
    if (st == null || !st.isObject()) return list;
    boolean alertCancelled = "CANCELLED".equalsIgnoreCase(st.path("state").asText(""));
    for (JsonNode d : st.path("unconfirmed")) {
      String devState = d.path("state").asText("");
      if (alertCancelled && "CANCELLED".equalsIgnoreCase(devState)) continue;
      if ("CANCELLED".equalsIgnoreCase(devState)) continue;
      list.add(new UnconfirmedRow(d.path("deviceCode").asText(),
          Integer.toString(d.path("floorNumber").asInt()),
          d.path("zoneCode").asText(), d.path("zoneLabel").asText(""),
          devState, d.path("received").asBoolean() ? "Đã nhận" : "Chưa",
          Integer.toString(d.path("attempts").asInt())));
    }
    return list;
  }

  static final String DEVICE_FLOOR_ALL_LABEL = "Tất cả tầng";

  static List<String> deviceFloorFilterChoices() {
    List<String> choices = new ArrayList<>(11);
    choices.add(DEVICE_FLOOR_ALL_LABEL);
    for (int f = 1; f <= 10; f++) {
      choices.add("Tầng " + f);
    }
    return choices;
  }

  static Integer parseDeviceFloorFilter(String choice) {
    if (choice == null) return null;
    String s = choice.trim();
    if (s.isEmpty() || DEVICE_FLOOR_ALL_LABEL.equalsIgnoreCase(s)) return null;
    if (s.startsWith("Tầng ")) {
      s = s.substring("Tầng ".length()).trim();
    }
    try {
      int f = Integer.parseInt(s);
      return f > 0 ? f : null;
    } catch (NumberFormatException e) {
      return null;
    }
  }

  static String normalizeDeviceSearchQuery(String raw) {
    if (raw == null) return null;
    String trimmed = raw.trim();
    return trimmed.isEmpty() ? null : trimmed;
  }

  static String formatDevicesStatusHint(JsonNode res) {
    if (res == null || !res.isObject()) return "";
    int shown = res.has("returnedCount")
        ? res.path("returnedCount").asInt(res.path("devices").size())
        : res.path("devices").size();
    int total = res.path("totalCount").asInt(shown);
    boolean truncated = res.path("truncated").asBoolean(false) || total > shown;
    if (truncated) {
      String totalText = total > shown ? Integer.toString(total) : (shown + "+");
      return "Hiển thị " + shown + " / " + totalText + " thiết bị (giới hạn khung EBSP 64 KiB)";
    }
    return shown > 0 ? ("Hiển thị " + shown + " thiết bị") : "";
  }

  // ---- Admin actions ---------------------------------------------------------

  private void refreshAdminAll() {
    refreshAdminAll(false);
  }

  private void refreshAdminAll(boolean showLoadStatus) {
    OperatorSession s = session;
    if (s == null || !s.isAdmin()) return;
    boolean onlyEnabled = onlyEnabledBox.isSelected();
    String query = normalizeDeviceSearchQuery(deviceSearchField == null ? null : deviceSearchField.getText());
    Integer floor = parseDeviceFloorFilter(deviceFloorFilterBox == null ? null : deviceFloorFilterBox.getValue());
    String auditAction = auditActionBox.getValue();
    String auditOutcome = auditOutcomeBox.getValue();
    long gen = adminRefreshGen.incrementAndGet();
    long devGen = adminDevicesGen.incrementAndGet();
    long audGen = adminAuditGen.incrementAndGet();
    bg.execute(() -> {
      try {
        JsonNode ov = s.adminOverview();
        JsonNode us = s.adminUsers();
        JsonNode gr = s.adminGrants();
        JsonNode dv = s.adminDevices(onlyEnabled, OperatorSession.DEFAULT_ADMIN_DEVICES_LIMIT, query, floor);
        JsonNode au = s.adminAudit(80, auditAction, auditOutcome);
        Platform.runLater(() -> {
          if (session != s || adminRefreshGen.get() != gen) return;
          ovUsers.setText("Users\n" + ov.path("users").asInt());
          ovGrants.setText("Grants\n" + ov.path("grants").asInt());
          ovDevices.setText("Devices bật/tổng\n" + ov.path("devicesEnabled").asInt() + "/" + ov.path("devicesTotal").asInt());
          ovOnline.setText("Online\n" + ov.path("devicesOnline").asInt());
          ovAlerts.setText("Alerts\n" + ov.path("activeAlerts").asInt());
          ovAudit.setText("Audit\n" + ov.path("audit").asInt());
          applyUsers(us);
          applyGrants(gr);
          if (adminDevicesGen.get() == devGen) applyDevices(dv);
          if (adminAuditGen.get() == audGen) applyAudit(au);
          if (showLoadStatus) {
            String devHint = formatDevicesStatusHint(dv);
            boolean truncated = dv != null && (dv.path("truncated").asBoolean(false)
                || dv.path("totalCount").asInt(0) > dv.path("devices").size());
            if (truncated && !devHint.isEmpty()) {
              setFeedback(adminFeedback, "Đã tải Admin · " + devHint, "#fbbf24");
            } else {
              setFeedback(adminFeedback, "Đã tải bảng quản trị hệ thống (SYSTEM_ADMIN · TLS).", "#4ade80");
            }
          }
        });
      } catch (Exception ex) {
        Platform.runLater(() -> {
          if (session == s) {
            setFeedback(adminFeedback, "Lỗi tải Admin: " + ex.getMessage(), "#f87171");
          }
        });
      }
    });
  }

  private void refreshAdminDevices() {
    OperatorSession s = session;
    if (s == null || !s.isAdmin()) return;
    boolean onlyEnabled = onlyEnabledBox.isSelected();
    String query = normalizeDeviceSearchQuery(deviceSearchField == null ? null : deviceSearchField.getText());
    Integer floor = parseDeviceFloorFilter(deviceFloorFilterBox == null ? null : deviceFloorFilterBox.getValue());
    long devGen = adminDevicesGen.incrementAndGet();
    bg.execute(() -> {
      try {
        JsonNode dv = s.adminDevices(onlyEnabled, OperatorSession.DEFAULT_ADMIN_DEVICES_LIMIT, query, floor);
        Platform.runLater(() -> {
          if (session != s || adminDevicesGen.get() != devGen) return;
          applyDevices(dv);
        });
      } catch (Exception ex) {
        Platform.runLater(() -> {
          if (session == s) {
            setFeedback(adminFeedback, "Lỗi tải danh sách thiết bị: " + ex.getMessage(), "#f87171");
          }
        });
      }
    });
  }

  private void refreshAdminAudit() {
    OperatorSession s = session;
    if (s == null || !s.isAdmin()) return;
    String auditAction = auditActionBox.getValue();
    String auditOutcome = auditOutcomeBox.getValue();
    long audGen = adminAuditGen.incrementAndGet();
    bg.execute(() -> {
      try {
        JsonNode au = s.adminAudit(80, auditAction, auditOutcome);
        Platform.runLater(() -> {
          if (session != s || adminAuditGen.get() != audGen) return;
          applyAudit(au);
        });
      } catch (Exception ex) {
        Platform.runLater(() -> {
          if (session == s) {
            setFeedback(adminFeedback, "Lỗi tải nhật ký kiểm toán: " + ex.getMessage(), "#f87171");
          }
        });
      }
    });
  }

  private void applyUsers(JsonNode res) {
    List<UserRow> rows = new ArrayList<>();
    for (JsonNode u : res.path("users")) {
      rows.add(new UserRow(u.path("userId").asText(), u.path("username").asText(),
          u.path("role").asText(), u.path("enabled").asBoolean(), u.path("createdAt").asText()));
    }
    usersData.setAll(rows);
  }

  private void applyGrants(JsonNode res) {
    List<GrantRow> rows = new ArrayList<>();
    for (JsonNode g : res.path("grants")) {
      String fl = g.path("floorNumber").isInt() ? "Tầng " + g.path("floorNumber").asInt() : "Toàn tòa nhà";
      rows.add(new GrantRow(g.path("grantId").asText(), g.path("username").asText(),
          g.path("role").asText(), g.path("buildingId").asText(), fl,
          g.path("scope").asText(), g.path("grantedAt").asText()));
    }
    grantsData.setAll(rows);
  }

  private void applyDevices(JsonNode res) {
    List<DeviceRow> rows = new ArrayList<>();
    for (JsonNode d : res.path("devices")) {
      rows.add(new DeviceRow(d.path("deviceId").asText(), d.path("deviceCode").asText(),
          Integer.toString(d.path("floorNumber").asInt()), d.path("zoneCode").asText(),
          d.path("zoneLabel").asText(), d.path("enabled").asBoolean(),
          d.path("online").asBoolean(), d.path("enrolledAt").asText()));
    }
    devicesData.setAll(rows);
    if (devicesStatusLabel != null) {
      String hint = formatDevicesStatusHint(res);
      boolean truncated = res != null && (res.path("truncated").asBoolean(false)
          || res.path("totalCount").asInt(0) > rows.size());
      devicesStatusLabel.setText(hint);
      devicesStatusLabel.setStyle(truncated
          ? "-fx-text-fill:#fbbf24;-fx-font-size:12;-fx-font-weight:bold;"
          : "-fx-text-fill:" + TEXT_MUTED + ";-fx-font-size:12;");
    }
  }

  private void applyAudit(JsonNode res) {
    List<AuditRow> rows = new ArrayList<>();
    for (JsonNode a : res.path("audit")) {
      rows.add(new AuditRow(a.path("occurredAt").asText(), a.path("actor").asText(),
          a.path("action").asText(), a.path("scope").asText(), a.path("outcome").asText()));
    }
    auditData.setAll(rows);
  }

  private void doToggleUser() {
    OperatorSession s = session;
    UserRow sel = usersTable.getSelectionModel().getSelectedItem();
    if (s == null || sel == null) return;
    boolean next = !sel.enabled();
    bg.execute(() -> {
      try {
        JsonNode r = s.toggleUser(sel.username(), next);
        Platform.runLater(() -> {
          if (r.path("ok").asBoolean(false)) {
            setFeedback(adminFeedback, "Đã " + (next ? "MỞ KHÓA" : "KHÓA TỨC THÌ") + " tài khoản " + sel.username(), "#4ade80");
            refreshAdminAll();
          } else {
            setFeedback(adminFeedback, "Từ chối: " + r.path("message").asText(), "#f87171");
          }
        });
      } catch (Exception ex) {
        Platform.runLater(() -> setFeedback(adminFeedback, "Lỗi: " + ex.getMessage(), "#f87171"));
      }
    });
  }

  private void doApproveGrant() {
    OperatorSession s = session;
    if (s == null) return;
    String user = grantUserBox.getEditor().getText().trim();
    String fv = grantFloorBox.getValue();
    String floorId = (fv == null || fv.startsWith("(")) ? null : floorIds.get(Integer.parseInt(fv));
    bg.execute(() -> {
      try {
        JsonNode r = s.approveGrant(user, null, floorId);
        Platform.runLater(() -> {
          if (r.path("ok").asBoolean(false)) {
            setFeedback(adminFeedback, "Đã cấp quyền PUBLISH cho " + user, "#4ade80");
            refreshAdminAll();
          } else {
            setFeedback(adminFeedback, "Từ chối: " + r.path("message").asText(), "#f87171");
          }
        });
      } catch (Exception ex) {
        Platform.runLater(() -> setFeedback(adminFeedback, "Lỗi: " + ex.getMessage(), "#f87171"));
      }
    });
  }

  private void doRevokeGrant() {
    OperatorSession s = session;
    GrantRow sel = grantsTable.getSelectionModel().getSelectedItem();
    if (s == null || sel == null) return;
    bg.execute(() -> {
      try {
        JsonNode r = s.revokeGrant(sel.grantId());
        Platform.runLater(() -> {
          if (r.path("ok").asBoolean(false)) {
            setFeedback(adminFeedback, "Đã thu hồi grant của " + sel.username(), "#fbbf24");
            refreshAdminAll();
          } else {
            setFeedback(adminFeedback, "Lỗi: " + r.path("message").asText(), "#f87171");
          }
        });
      } catch (Exception ex) {
        Platform.runLater(() -> setFeedback(adminFeedback, "Lỗi: " + ex.getMessage(), "#f87171"));
      }
    });
  }

  private void doEnrollDevice() {
    OperatorSession s = session;
    if (s == null) return;
    String code = enrollCodeField.getText().trim();
    int floor = Integer.parseInt(enrollFloorBox.getValue());
    String zone = enrollZoneBox.getValue();
    bg.execute(() -> {
      try {
        JsonNode r = s.enrollDevice(code, floor, zone);
        Platform.runLater(() -> {
          if (r.path("ok").asBoolean(false)) {
            String secret = r.path("oneTimeSecret").asText();
            setFeedback(adminFeedback, "Đã đăng ký " + code + " với mật khẩu riêng (Argon2id).", "#4ade80");
            Alert dlg = new Alert(Alert.AlertType.INFORMATION);
            dlg.initModality(Modality.NONE);
            dlg.setTitle("Cấp phát thiết bị thành công");
            dlg.setHeaderText("Mật khẩu riêng cho " + code + " (chỉ hiển thị 1 lần duy nhất!)");
            TextArea ta = new TextArea("Device Code : " + code + "\nOne-Time Secret: " + secret
                + "\n\nLệnh chạy Client:\nDEVICE_SECRET=" + secret + " ./run client " + code + " auto");
            ta.setEditable(false);
            ta.setPrefRowCount(5);
            dlg.getDialogPane().setContent(ta);
            disableMnemonicParsing(dlg.getDialogPane(), ButtonType.OK);
            dlg.show();
            refreshAdminAll();
          } else {
            setFeedback(adminFeedback, "Từ chối: " + r.path("message").asText(), "#f87171");
          }
        });
      } catch (Exception ex) {
        Platform.runLater(() -> setFeedback(adminFeedback, "Lỗi: " + ex.getMessage(), "#f87171"));
      }
    });
  }

  private void doToggleDevice() {
    OperatorSession s = session;
    DeviceRow sel = devicesTable.getSelectionModel().getSelectedItem();
    if (s == null || sel == null) return;
    boolean next = !sel.enabled();
    bg.execute(() -> {
      try {
        JsonNode r = s.toggleDevice(sel.deviceCode(), next);
        Platform.runLater(() -> {
          if (r.path("ok").asBoolean(false)) {
            setFeedback(adminFeedback, "Đã " + (next ? "BẬT" : "KHÓA & NGẮT KẾT NỐI") + " thiết bị " + sel.deviceCode(), "#4ade80");
            refreshAdminAll();
          } else {
            setFeedback(adminFeedback, "Lỗi: " + r.path("message").asText(), "#f87171");
          }
        });
      } catch (Exception ex) {
        Platform.runLater(() -> setFeedback(adminFeedback, "Lỗi: " + ex.getMessage(), "#f87171"));
      }
    });
  }

  // ---- UI helpers ------------------------------------------------------------

  private static VBox card(String title, javafx.scene.Node... children) {
    Label h = new Label(title);
    h.setMnemonicParsing(false);
    h.setMinHeight(Region.USE_PREF_SIZE);
    h.setStyle("-fx-text-fill:" + TEXT_MAIN + ";-fx-font-size:14;-fx-font-weight:bold;");
    VBox v = new VBox(8);
    v.getChildren().add(h);
    v.getChildren().addAll(children);
    v.setPadding(new Insets(12));
    v.setStyle("-fx-background-color:" + PANEL_BG + ";-fx-background-radius:8;-fx-border-color:#334155;-fx-border-radius:8;");
    return v;
  }

  private static Label muted(String text) {
    Label l = new Label(text);
    l.setStyle("-fx-text-fill:" + TEXT_MUTED + ";-fx-font-size:12;");
    return l;
  }

  private static Label fixedLabel(String text) {
    Label l = muted(text);
    l.setMinWidth(Region.USE_PREF_SIZE);
    return l;
  }

  /** Headless-testable Roll-Call / Overview stat-card layout avoiding 125% DPI vertical clipping. */
  record StatCardLayout(double minWidth, double minHeight, double vPadding, double hPadding,
                        double lineSpacing, boolean mnemonicParsing) {
    String cssStyle(String color) {
      return "-fx-background-color:" + color
          + ";-fx-text-fill:white;-fx-font-weight:bold;-fx-font-size:12;"
          + "-fx-line-spacing:" + (int) lineSpacing + ";"
          + "-fx-padding:" + (int) vPadding + " " + (int) hPadding + ";"
          + "-fx-background-radius:6;-fx-alignment:center;";
    }
  }

  static StatCardLayout statCardLayout() {
    return new StatCardLayout(104.0, Region.USE_PREF_SIZE, 10.0, 14.0, 3.0, false);
  }

  static Label statBox(String label, String value, String color) {
    StatCardLayout layout = statCardLayout();
    Label l = new Label(label + "\n" + value);
    l.setMnemonicParsing(layout.mnemonicParsing());
    l.setTextAlignment(TextAlignment.CENTER);
    l.setAlignment(Pos.CENTER);
    l.setPadding(new Insets(layout.vPadding(), layout.hPadding(), layout.vPadding(), layout.hPadding()));
    l.setStyle(layout.cssStyle(color));
    l.setMinWidth(layout.minWidth());
    l.setMinHeight(layout.minHeight());
    l.setPrefHeight(Region.USE_COMPUTED_SIZE);
    return l;
  }

  private static TextField styledField(String val, double width) {
    TextField f = new TextField(val);
    f.setPrefWidth(width);
    return f;
  }

  static ClientApp.ControlSpec literalControlSpec(String text) {
    return new ClientApp.ControlSpec(text, false);
  }

  static Button accentBtn(String text, String color) {
    ClientApp.ControlSpec spec = literalControlSpec(text);
    Button b = new Button(spec.text());
    b.setMnemonicParsing(spec.mnemonicParsing());
    b.setStyle("-fx-background-color:" + color + ";-fx-text-fill:white;-fx-font-weight:bold;-fx-background-radius:6;-fx-padding:6 12;-fx-cursor:hand;");
    return b;
  }

  static CheckBox noMnemonicCheckBox(String text) {
    ClientApp.ControlSpec spec = literalControlSpec(text);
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

  private static void setFeedback(Label label, String text, String color) {
    label.setText(text);
    label.setStyle("-fx-text-fill:" + color + ";-fx-font-weight:bold;-fx-padding:6 0;");
  }

  private static <T> TableColumn<T, String> col(String name, double width, java.util.function.Function<T, String> fn) {
    TableColumn<T, String> c = new TableColumn<>(name);
    c.setPrefWidth(width);
    c.setCellValueFactory(d -> new SimpleStringProperty(fn.apply(d.getValue())));
    return c;
  }

  private void shutdown() {
    disconnectNow();
    bg.shutdownNow();
  }

  @Override public void stop() { shutdown(); }

  public static void main(String[] args) {
    launch(args);
  }
}
