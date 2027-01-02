package aegis.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.Labeled;
import javafx.scene.control.ListCell;
import javafx.scene.control.PasswordField;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.text.TextAlignment;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.util.Duration;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.regex.Pattern;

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
  record FilterChoice(String code, String label) {
    @Override public String toString() { return label; }
  }

  record AuditDateRange(LocalDate fromDate, LocalDate toDate, String fromIso, String toIso) {}

  record AuditFilterState(
      int limit, int offset, String action, String outcome, String query,
      String fromIso, String toIso, String incidentType, String severity,
      Integer floorNumber, boolean excludeDuplicates) {
    ObjectNode toWirePayload() {
      return OperatorSession.buildAdminAuditPayload(
          limit, offset, action, outcome, query, fromIso, toIso,
          incidentType, severity, floorNumber, excludeDuplicates);
    }
  }

  record AuditSeveritySummary(int totalMatched, int shownCount,
                              int critical, int emergency, int warning, int info) {}

  record AuditRow(String seqNo, String at, String severity, String incidentType,
                  String actor, String action, String scope, String outcome,
                  String detail, String hash, String prevHash) {}

  private final ExecutorService bg = Executors.newVirtualThreadPerTaskExecutor();
  private volatile OperatorSession session;
  private Stage primaryStage;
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
  private ComboBox<String> grantUserBox, grantFloorBox, auditFloorFilterBox, auditActionBox, auditOutcomeBox;
  private TextField auditSearchField;
  private ComboBox<FilterChoice> auditTimePresetBox, auditIncidentTypeBox, auditSeverityBox;
  private DatePicker auditFromDatePicker, auditToDatePicker;
  private CheckBox auditExcludeDupBox;
  private PauseTransition auditSearchDebounce;
  private boolean resettingAuditFilters;
  private Label auditTotalBadge, auditCritBadge, auditEmergBadge, auditWarnBadge, auditInfoBadge;
  private TableView<AuditRow> auditTable;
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
  static final long CLIPBOARD_AUTO_CLEAR_MS = 45_000L;
  private PauseTransition clipboardClearTimer;

  @Override
  public void start(Stage stage) {
    this.primaryStage = stage;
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
    String user = "admin";
    String pass = "";
    if (env != null) {
      String envTsPass = env.get(ClientConfig.ENV_TRUSTSTORE_PASSWORD);
      if (envTsPass != null && !envTsPass.isBlank()) tsPass = envTsPass;
      String envPw = env.get("AEGIS_PASSWORD");
      if (envPw != null && !envPw.isBlank()) pass = envPw;
      String envKs = env.get(ClientConfig.ENV_CLIENT_KEYSTORE);
      if (envKs != null && !envKs.isBlank()) ck = Path.of(envKs.trim());
      String envKp = env.get(ClientConfig.ENV_CLIENT_KEYPASS);
      if (envKp != null && !envKp.isBlank()) ckPass = envKp;
    }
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
    Button resetDbBtn = accentBtn("Xóa sạch DB (Demo lại)", "#dc2626");
    resetDbBtn.setTooltip(new Tooltip("Xóa sạch lịch sử hoặc đưa Database về mặc định (ADMIN_DB_RESET)"));
    resetDbBtn.setOnAction(e -> openResetDatabaseDialog());
    adminFeedback = new Label("Chỉ SYSTEM_ADMIN truy cập được (xác thực qua EBSP/2.0 TLS).");
    adminFeedback.setStyle("-fx-text-fill:#93c5fd;");
    adminFeedback.setWrapText(true);
    HBox ovBar = new HBox(8, ovUsers, ovGrants, ovDevices, ovOnline, ovAlerts, ovAudit, refreshAll, resetDbBtn);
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
    Button createUserBtn = accentBtn("+ Tạo tài khoản (User)", "#16a34a");
    createUserBtn.setOnAction(e -> openCreateUserDialog());
    Button updateRoleBtn = accentBtn("Đổi quyền", "#2563eb");
    updateRoleBtn.setOnAction(e -> openUpdateUserRoleDialog());
    Button resetPwBtn = accentBtn("Đặt lại mật khẩu", "#7c3aed");
    resetPwBtn.setOnAction(e -> openResetPasswordDialog());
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
    Button enrollBtn = accentBtn("+ Đăng ký thiết bị", "#16a34a");
    enrollBtn.setOnAction(e -> openEnrollDeviceDialog());
    Button rotateSecretBtn = accentBtn("Xoay secret", "#7c3aed");
    rotateSecretBtn.setOnAction(e -> openRotateDeviceSecretDialog());
    Button hwTestBtn = accentBtn("Test mạch Board", "#0284c7");
    hwTestBtn.setTooltip(new Tooltip("Chạy kiểm tra phần cứng từ xa (DEVICE_HW_TEST) trên thiết bị đang ONLINE"));
    hwTestBtn.setOnAction(e -> openDeviceHwTestDialog());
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

    HBox enrollRow = new HBox(8, enrollBtn, rotateSecretBtn, hwTestBtn, toggleDevBtn);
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

    // Audit Log (unified filter contract: time presets + DatePickers, incidentType, severity, floor, action, outcome, search, CSV)
    auditSearchField = styledField("", 230);
    auditSearchField.setPromptText("Tìm tác nhân, hành động, phạm vi, chi tiết...");

    auditTimePresetBox = new ComboBox<>(FXCollections.observableArrayList(auditTimePresetChoices()));
    auditTimePresetBox.setValue(auditTimePresetBox.getItems().get(0));

    auditFromDatePicker = new DatePicker();
    auditFromDatePicker.setPromptText("Từ ngày");
    auditFromDatePicker.setPrefWidth(132);
    auditFromDatePicker.setDisable(true);

    auditToDatePicker = new DatePicker();
    auditToDatePicker.setPromptText("Đến ngày");
    auditToDatePicker.setPrefWidth(132);
    auditToDatePicker.setDisable(true);

    auditIncidentTypeBox = new ComboBox<>(FXCollections.observableArrayList(auditIncidentTypeChoices()));
    auditIncidentTypeBox.setValue(auditIncidentTypeBox.getItems().get(0));

    auditSeverityBox = new ComboBox<>(FXCollections.observableArrayList(auditSeverityChoices()));
    auditSeverityBox.setValue(auditSeverityBox.getItems().get(0));

    auditFloorFilterBox = new ComboBox<>(FXCollections.observableArrayList(auditFloorFilterChoices()));
    auditFloorFilterBox.setValue(AUDIT_FLOOR_ALL_LABEL);

    auditActionBox = new ComboBox<>(FXCollections.observableArrayList(auditActionChoices()));
    auditActionBox.setValue("ALL");

    auditOutcomeBox = new ComboBox<>(FXCollections.observableArrayList(auditOutcomeChoices()));
    auditOutcomeBox.setValue("ALL");

    auditExcludeDupBox = noMnemonicCheckBox("Ẩn tin trùng (DUPLICATE)");
    auditExcludeDupBox.setStyle("-fx-text-fill:" + TEXT_MAIN + ";");
    auditExcludeDupBox.setMinWidth(Region.USE_PREF_SIZE);

    Button auditRefreshBtn = accentBtn("Lọc nhật ký", "#0284c7");
    Button auditResetBtn = accentBtn("Đặt lại bộ lọc", "#475569");
    Button auditExportCsvBtn = accentBtn("Xuất CSV", "#0f766e");

    auditSearchDebounce = new PauseTransition(Duration.millis(300));
    auditSearchDebounce.setOnFinished(e -> refreshAdminAudit());
    auditSearchField.textProperty().addListener((obs, oldVal, newVal) -> {
      if (!resettingAuditFilters) auditSearchDebounce.playFromStart();
    });
    auditSearchField.setOnAction(e -> {
      auditSearchDebounce.stop();
      refreshAdminAudit();
    });

    auditTimePresetBox.setOnAction(e -> {
      if (resettingAuditFilters) return;
      FilterChoice chosen = auditTimePresetBox.getValue();
      String code = chosen == null ? "ALL" : chosen.code();
      boolean custom = "CUSTOM".equals(code);
      resettingAuditFilters = true;
      try {
        auditFromDatePicker.setDisable(!custom);
        auditToDatePicker.setDisable(!custom);
        if (!custom) {
          AuditDateRange range = computeAuditDateRange(code, null, null);
          auditFromDatePicker.setValue(range.fromDate());
          auditToDatePicker.setValue(range.toDate());
        }
      } finally {
        resettingAuditFilters = false;
      }
      auditSearchDebounce.stop();
      refreshAdminAudit();
    });

    Runnable triggerAuditFilterRefresh = () -> {
      if (!resettingAuditFilters) {
        auditSearchDebounce.stop();
        refreshAdminAudit();
      }
    };
    auditFromDatePicker.valueProperty().addListener((obs, oldVal, newVal) -> triggerAuditFilterRefresh.run());
    auditToDatePicker.valueProperty().addListener((obs, oldVal, newVal) -> triggerAuditFilterRefresh.run());
    auditIncidentTypeBox.setOnAction(e -> triggerAuditFilterRefresh.run());
    auditSeverityBox.setOnAction(e -> triggerAuditFilterRefresh.run());
    auditFloorFilterBox.setOnAction(e -> triggerAuditFilterRefresh.run());
    auditActionBox.setOnAction(e -> triggerAuditFilterRefresh.run());
    auditOutcomeBox.setOnAction(e -> triggerAuditFilterRefresh.run());
    auditExcludeDupBox.setOnAction(e -> triggerAuditFilterRefresh.run());
    auditRefreshBtn.setOnAction(e -> {
      auditSearchDebounce.stop();
      refreshAdminAudit();
    });
    auditResetBtn.setOnAction(e -> resetAuditFilters());
    auditExportCsvBtn.setOnAction(e -> exportAuditCsv());

    FlowPane auditFilterRow1 = new FlowPane(8, 6,
        fixedLabel("Tìm kiếm:"), auditSearchField,
        fixedLabel("Thời gian:"), auditTimePresetBox,
        fixedLabel("Từ ngày:"), auditFromDatePicker,
        fixedLabel("Đến ngày:"), auditToDatePicker);
    auditFilterRow1.setAlignment(Pos.CENTER_LEFT);

    FlowPane auditFilterRow2 = new FlowPane(8, 6,
        fixedLabel("Loại sự cố:"), auditIncidentTypeBox,
        fixedLabel("Mức độ:"), auditSeverityBox,
        fixedLabel("Tầng:"), auditFloorFilterBox,
        fixedLabel("Hành động:"), auditActionBox,
        fixedLabel("Kết quả:"), auditOutcomeBox);
    auditFilterRow2.setAlignment(Pos.CENTER_LEFT);

    HBox auditActionRow = new HBox(8,
        auditExcludeDupBox, auditRefreshBtn, auditResetBtn, auditExportCsvBtn);
    auditActionRow.setAlignment(Pos.CENTER_LEFT);

    auditTotalBadge = auditSummaryBadge("Tổng khớp: 0", "#334155");
    auditCritBadge = auditSummaryBadge("CRITICAL: 0", "#991b1b");
    auditEmergBadge = auditSummaryBadge("EMERGENCY: 0", "#c2410c");
    auditWarnBadge = auditSummaryBadge("WARNING: 0", "#b45309");
    auditInfoBadge = auditSummaryBadge("INFO: 0", "#1d4ed8");
    bindAuditSeverityBadgeClick(auditCritBadge, "CRITICAL");
    bindAuditSeverityBadgeClick(auditEmergBadge, "EMERGENCY");
    bindAuditSeverityBadgeClick(auditWarnBadge, "WARNING");
    bindAuditSeverityBadgeClick(auditInfoBadge, "INFO");

    HBox auditSummaryBar = new HBox(8,
        auditTotalBadge, auditCritBadge, auditEmergBadge, auditWarnBadge, auditInfoBadge);
    auditSummaryBar.setAlignment(Pos.CENTER_LEFT);
    auditSummaryBar.setMinHeight(Region.USE_PREF_SIZE);

    auditTable = new TableView<>(auditData);
    auditTable.setPrefHeight(260);
    auditTable.setPlaceholder(new Label("Không có bản ghi nhật ký kiểm toán nào khớp bộ lọc."));

    TableColumn<AuditRow, String> colAt = col("Thời gian", 165, AuditRow::at);
    TableColumn<AuditRow, String> colSev = styledAuditCol("Mức độ", 95, AuditRow::severity,
        OperatorApp::auditSeverityCellStyle);
    TableColumn<AuditRow, String> colInc = styledAuditCol("Loại sự cố", 145,
        r -> formatIncidentTypeDisplay(r.incidentType()),
        r -> auditIncidentTypeCellStyle(r.incidentType()));
    TableColumn<AuditRow, String> colActor = col("Tác nhân", 125, AuditRow::actor);
    TableColumn<AuditRow, String> colAct = col("Hành động", 165, AuditRow::action);
    TableColumn<AuditRow, String> colScope = col("Phạm vi", 140, AuditRow::scope);
    TableColumn<AuditRow, String> colOut = styledAuditCol("Kết quả", 95, AuditRow::outcome,
        OperatorApp::auditOutcomeCellStyle);
    TableColumn<AuditRow, String> colDetail = col("Chi tiết", 260, AuditRow::detail);
    auditTable.getColumns().setAll(List.of(colAt, colSev, colInc, colActor, colAct, colScope, colOut, colDetail));

    VBox content = new VBox(12,
        card("Tổng quan hệ thống (ADMIN_QUERY qua TLS)", ovBar, adminFeedback),
        card("Người dùng & Phân quyền RBAC",
            new HBox(8, createUserBtn, updateRoleBtn, resetPwBtn, toggleUserBtn), usersTable,
            new HBox(8, muted("User:"), grantUserBox, muted("Tầng:"), grantFloorBox, approveGrantBtn, revokeGrantBtn),
            grantsTable),
        card("Quản lý & Cấp phát thiết bị (Per-device Argon2id Secret)",
            enrollRow,
            deviceFilterRow,
            devicesStatusLabel,
            devicesTable),
        card("Nhật ký kiểm toán bất biến (Append-Only Audit)",
            auditFilterRow1,
            auditFilterRow2,
            auditActionRow,
            auditSummaryBar,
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
          passField.clear();
          initialPass = "";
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
    if (auditSearchDebounce != null) auditSearchDebounce.stop();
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

  private static final Pattern ACCOUNT_IDENT_RE = Pattern.compile("^[A-Za-z0-9._-]{3,48}$");
  private static final int MIN_SECRET_LEN = 8;
  private static final int MAX_SECRET_LEN = 128;

  static List<String> userRoleChoices() {
    return List.of("SYSTEM_ADMIN", "SECURITY_OPERATOR", "FLOOR_MANAGER", "EMPLOYEE");
  }

  static final String AUDIT_FLOOR_ALL_LABEL = "Tất cả";
  static final LocalTime AUDIT_END_OF_DAY = LocalTime.of(23, 59, 59, 999_000_000);
  static final String AUDIT_CSV_HEADER =
      "seq_no,occurred_at,severity,incident_type,outcome,action,actor,scope,detail,sha256_hash,prev_hash";

  static List<FilterChoice> auditTimePresetChoices() {
    return List.of(
        new FilterChoice("ALL", "Tất cả"),
        new FilterChoice("TODAY", "Hôm nay"),
        new FilterChoice("THIS_WEEK", "Tuần này"),
        new FilterChoice("THIS_MONTH", "Tháng này"),
        new FilterChoice("LAST_7D", "7 ngày qua"),
        new FilterChoice("LAST_30D", "30 ngày qua"),
        new FilterChoice("CUSTOM", "Tùy chọn"));
  }

  static List<FilterChoice> auditIncidentTypeChoices() {
    return List.of(
        new FilterChoice("ALL", "Tất cả loại sự cố"),
        new FilterChoice("FIRE", "Cháy (FIRE)"),
        new FilterChoice("GAS_LEAK", "Khí gas (GAS_LEAK)"),
        new FilterChoice("EVAC_SOS", "Sơ tán / SOS (EVAC_SOS)"),
        new FilterChoice("SECURITY", "An ninh (SECURITY)"),
        new FilterChoice("INFRASTRUCTURE", "Hạ tầng (INFRASTRUCTURE)"),
        new FilterChoice("ALL_CLEAR", "Báo an toàn (ALL_CLEAR)"),
        new FilterChoice("OFFSITE", "Ngoài LAN (OFFSITE)"),
        new FilterChoice("ADMIN_SECURITY", "Quản trị & Bảo mật (ADMIN_SECURITY)"));
  }

  static List<FilterChoice> auditSeverityChoices() {
    return List.of(
        new FilterChoice("ALL", "Tất cả mức độ"),
        new FilterChoice("CRITICAL", "CRITICAL"),
        new FilterChoice("EMERGENCY", "EMERGENCY"),
        new FilterChoice("WARNING", "WARNING"),
        new FilterChoice("INFO", "INFO"));
  }

  static List<String> auditFloorFilterChoices() {
    List<String> choices = new ArrayList<>(11);
    choices.add(AUDIT_FLOOR_ALL_LABEL);
    for (int f = 1; f <= 10; f++) {
      choices.add("Tầng " + f);
    }
    return choices;
  }

  static Integer parseAuditFloorFilter(String choice) {
    if (choice == null) return null;
    String s = choice.trim();
    if (s.isEmpty() || AUDIT_FLOOR_ALL_LABEL.equalsIgnoreCase(s)
        || DEVICE_FLOOR_ALL_LABEL.equalsIgnoreCase(s) || "ALL".equalsIgnoreCase(s)) {
      return null;
    }
    return parseDeviceFloorFilter(s);
  }

  static List<String> auditActionChoices() {
    return List.of(
        "ALL", "PUBLISH", "UPDATE", "CANCEL", "ACK_RECEIVED", "ACK_USER", "DEVICE_SOS",
        "OFFSITE_DISPATCH", "OFFSITE_CONFIG_UPDATED", "SENSOR_AUTO_ESCALATED",
        "MANUAL_EVAC_BROADCAST", "REPORT_STATUS_UPDATE", "SYSTEM_MODE_UPDATE", "SENSOR_POLICY_UPDATE",
        "DEVICE_ENROLLED", "DEVICE_SECRET_ROTATED", "DEVICE_HW_TEST", "DEVICE_DISABLED", "DEVICE_ENABLED",
        "USER_CREATED", "USER_ROLE_UPDATED", "USER_PASSWORD_RESET", "USER_DISABLED", "USER_ENABLED",
        "OPERATOR_GRANT_APPROVED", "OPERATOR_GRANT_REVOKED", "DB_RESET");
  }

  static List<String> auditOutcomeChoices() {
    return List.of("ALL", "OK", "FORBIDDEN", "DENIED", "FAILED", "PARTIAL", "TIMEOUT", "CONFLICT", "DUPLICATE");
  }

  static AuditDateRange computeAuditDateRange(String presetCode, LocalDate customFrom, LocalDate customTo) {
    return computeAuditDateRange(presetCode, customFrom, customTo, LocalDate.now(), ZoneId.systemDefault());
  }

  static AuditDateRange computeAuditDateRange(String presetCode, LocalDate customFrom, LocalDate customTo,
                                              LocalDate today, ZoneId zone) {
    ZoneId effectiveZone = zone == null ? ZoneId.systemDefault() : zone;
    LocalDate baseToday = today == null ? LocalDate.now(effectiveZone) : today;
    String code = presetCode == null ? "ALL" : presetCode.trim().toUpperCase(Locale.ROOT);
    LocalDate start;
    LocalDate end;
    switch (code) {
      case "TODAY" -> {
        start = baseToday;
        end = baseToday;
      }
      case "THIS_WEEK" -> {
        start = baseToday.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        end = baseToday;
      }
      case "THIS_MONTH" -> {
        start = baseToday.withDayOfMonth(1);
        end = baseToday;
      }
      case "LAST_7D" -> {
        start = baseToday.minusDays(6);
        end = baseToday;
      }
      case "LAST_30D" -> {
        start = baseToday.minusDays(29);
        end = baseToday;
      }
      case "CUSTOM" -> {
        start = customFrom;
        end = customTo;
        if (start != null && end != null && start.isAfter(end)) {
          LocalDate tmp = start;
          start = end;
          end = tmp;
        }
      }
      default -> {
        return new AuditDateRange(null, null, null, null);
      }
    }
    String fromIso = start == null ? null : start.atStartOfDay(effectiveZone).toInstant().toString();
    String toIso = end == null ? null : end.atTime(AUDIT_END_OF_DAY).atZone(effectiveZone).toInstant().toString();
    return new AuditDateRange(start, end, fromIso, toIso);
  }

  static AuditFilterState buildAuditFilterState(
      int limit, int offset, String action, String outcome, String query,
      String timePresetCode, LocalDate customFrom, LocalDate customTo,
      LocalDate today, ZoneId zone,
      String incidentType, String severity, String floorChoice, boolean excludeDuplicates) {
    AuditDateRange range = computeAuditDateRange(timePresetCode, customFrom, customTo, today, zone);
    return new AuditFilterState(
        limit, offset, action, outcome, normalizeDeviceSearchQuery(query),
        range.fromIso(), range.toIso(), incidentType, severity,
        parseAuditFloorFilter(floorChoice), excludeDuplicates);
  }

  static String formatIncidentTypeDisplay(String code) {
    if (code == null || code.isBlank()) return "—";
    return switch (code.trim().toUpperCase(Locale.ROOT)) {
      case "FIRE" -> "Cháy (FIRE)";
      case "GAS_LEAK" -> "Khí gas (GAS_LEAK)";
      case "EVAC_SOS" -> "Sơ tán / SOS";
      case "SECURITY" -> "An ninh";
      case "INFRASTRUCTURE" -> "Hạ tầng";
      case "ALL_CLEAR" -> "Báo an toàn";
      case "OFFSITE" -> "Ngoài LAN";
      case "ADMIN_SECURITY" -> "Quản trị & Bảo mật";
      default -> code.trim();
    };
  }

  static String inferAuditSeverityFallback(String action, String outcome, String detail) {
    String act = action == null ? "" : action.trim().toUpperCase(Locale.ROOT);
    String out = outcome == null ? "" : outcome.trim().toUpperCase(Locale.ROOT);
    String det = detail == null ? "" : detail.toUpperCase(Locale.ROOT);
    if ("FORBIDDEN".equals(out) || "DENIED".equals(out)
        || "MANUAL_EVAC_BROADCAST".equals(act) || "DELIVERY_FAILED".equals(act) || "DB_RESET".equals(act)
        || det.contains("CRITICAL") || det.contains("SENSOR_FIRE")) {
      return "CRITICAL";
    }
    if ("DEVICE_SOS".equals(act) || det.contains("EMERGENCY") || det.contains("SENSOR_GAS")) {
      return "EMERGENCY";
    }
    if ("TIMEOUT".equals(out) || "FAILED".equals(out) || "PARTIAL".equals(out) || "CONFLICT".equals(out)
        || "RETRY".equals(act) || "SENSOR_AUTO_ARMED".equals(act) || "HEARTBEAT_SUSPECT".equals(act)
        || "SLOW_CLIENT_DISCONNECT".equals(act) || "SESSION_TTL_EXPIRED".equals(act)
        || det.contains("WARNING")) {
      return "WARNING";
    }
    return "INFO";
  }

  static String inferAuditIncidentTypeFallback(String action, String detail) {
    String act = action == null ? "" : action.trim().toUpperCase(Locale.ROOT);
    String det = detail == null ? "" : detail.toUpperCase(Locale.ROOT);
    if (act.startsWith("OFFSITE_")) return "OFFSITE";
    if ("CANCEL".equals(act) || "ACK_CANCEL".equals(act) || det.contains("ALL_CLEAR")) return "ALL_CLEAR";
    if ("MANUAL_EVAC_BROADCAST".equals(act) || "DEVICE_SOS".equals(act)) return "EVAC_SOS";
    if (det.contains("SENSOR_FIRE") || det.contains("FIRE")) return "FIRE";
    if (det.contains("SENSOR_GAS") || det.contains("GAS_LEAK")) return "GAS_LEAK";
    if (det.contains("SECURITY")) return "SECURITY";
    if ("REPORT_STATUS_UPDATE".equals(act) || det.contains("FACILITY")
        || det.contains("POWER_OUTAGE") || det.contains("WATER_LEAK") || det.contains("NET_OUTAGE")) {
      return "INFRASTRUCTURE";
    }
    if (act.startsWith("USER_") || act.startsWith("DEVICE_") || act.startsWith("OPERATOR_GRANT_")
        || act.startsWith("AUTH_") || "DB_RESET".equals(act) || "HA_PROMOTED".equals(act)
        || "RECOVERY".equals(act) || "SENSOR_POLICY_UPDATE".equals(act)
        || "SYSTEM_MODE_UPDATE".equals(act) || "SESSION_TTL_EXPIRED".equals(act)) {
      return "ADMIN_SECURITY";
    }
    return "";
  }

  static List<AuditRow> parseAuditRows(JsonNode res) {
    List<AuditRow> rows = new ArrayList<>();
    if (res == null || !res.isObject()) return rows;
    for (JsonNode a : res.path("audit")) {
      String seqNo = a.has("seqNo") && !a.get("seqNo").isNull() ? a.path("seqNo").asText("") : "";
      String at = a.path("occurredAt").asText("");
      String actor = a.path("actor").asText("");
      String action = a.path("action").asText("");
      String scope = a.path("scope").asText("");
      String outcome = a.path("outcome").asText("");
      String detail = a.path("detail").asText("");
      String sev = a.path("severity").asText("").trim().toUpperCase(Locale.ROOT);
      if (sev.isEmpty()) sev = inferAuditSeverityFallback(action, outcome, detail);
      String inc = a.path("incidentType").asText("").trim().toUpperCase(Locale.ROOT);
      if (inc.isEmpty()) inc = inferAuditIncidentTypeFallback(action, detail);
      String hash = a.path("hash").asText("");
      String prevHash = a.path("prevHash").asText("");
      rows.add(new AuditRow(seqNo, at, sev, inc, actor, action, scope, outcome, detail, hash, prevHash));
    }
    return rows;
  }

  static AuditSeveritySummary extractAuditSeveritySummary(JsonNode res, List<AuditRow> rows) {
    int shown = rows == null ? 0 : rows.size();
    int total = (res != null && res.has("dbTotalCount") && res.get("dbTotalCount").isNumber())
        ? res.get("dbTotalCount").asInt(shown)
        : shown;
    JsonNode sc = res == null ? null : res.get("severityCounts");
    if (sc != null && sc.isObject()) {
      return new AuditSeveritySummary(
          total, shown,
          sc.path("CRITICAL").asInt(0),
          sc.path("EMERGENCY").asInt(0),
          sc.path("WARNING").asInt(0),
          sc.path("INFO").asInt(0));
    }
    int crit = 0, emerg = 0, warn = 0, info = 0;
    if (rows != null) {
      for (AuditRow r : rows) {
        switch (r.severity() == null ? "" : r.severity().toUpperCase(Locale.ROOT)) {
          case "CRITICAL" -> crit++;
          case "EMERGENCY" -> emerg++;
          case "WARNING" -> warn++;
          default -> info++;
        }
      }
    }
    return new AuditSeveritySummary(total, shown, crit, emerg, warn, info);
  }

  static String escapeCsvCell(String raw) {
    if (raw == null || raw.isEmpty()) return "";
    String s = raw;
    char first = s.charAt(0);
    String stripped = s.stripLeading();
    char firstNonWs = stripped.isEmpty() ? '\0' : stripped.charAt(0);
    if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r'
        || firstNonWs == '=' || firstNonWs == '+' || firstNonWs == '-' || firstNonWs == '@') {
      s = "'" + s;
    }
    boolean needQuote = false;
    for (int i = 0; i < s.length(); i++) {
      char ch = s.charAt(i);
      if (ch == ',' || ch == '"' || ch == '\n' || ch == '\r') {
        needQuote = true;
        break;
      }
    }
    if (!needQuote) return s;
    return "\"" + s.replace("\"", "\"\"") + "\"";
  }

  static String buildAuditCsv(List<AuditRow> rows) {
    StringBuilder sb = new StringBuilder(AUDIT_CSV_HEADER).append("\r\n");
    if (rows != null) {
      for (AuditRow r : rows) {
        sb.append(escapeCsvCell(r.seqNo())).append(',')
            .append(escapeCsvCell(r.at())).append(',')
            .append(escapeCsvCell(r.severity())).append(',')
            .append(escapeCsvCell(r.incidentType())).append(',')
            .append(escapeCsvCell(r.outcome())).append(',')
            .append(escapeCsvCell(r.action())).append(',')
            .append(escapeCsvCell(r.actor())).append(',')
            .append(escapeCsvCell(r.scope())).append(',')
            .append(escapeCsvCell(r.detail())).append(',')
            .append(escapeCsvCell(r.hash())).append(',')
            .append(escapeCsvCell(r.prevHash())).append("\r\n");
      }
    }
    return sb.toString();
  }

  static String auditSeverityCellStyle(AuditRow row) {
    if (row == null || row.severity() == null) return "";
    return switch (row.severity().toUpperCase(Locale.ROOT)) {
      case "CRITICAL" -> "-fx-font-weight:bold;-fx-text-fill:#ffffff;-fx-background-color:#b91c1c;-fx-alignment:CENTER;";
      case "EMERGENCY" -> "-fx-font-weight:bold;-fx-text-fill:#ffffff;-fx-background-color:#c2410c;-fx-alignment:CENTER;";
      case "WARNING" -> "-fx-font-weight:bold;-fx-text-fill:#ffffff;-fx-background-color:#b45309;-fx-alignment:CENTER;";
      case "INFO" -> "-fx-font-weight:bold;-fx-text-fill:#ffffff;-fx-background-color:#1d4ed8;-fx-alignment:CENTER;";
      default -> "-fx-alignment:CENTER;";
    };
  }

  static String auditIncidentTypeCellStyle(String code) {
    if (code == null || code.isBlank()) return "";
    return switch (code.trim().toUpperCase(Locale.ROOT)) {
      case "FIRE" -> "-fx-font-weight:bold;-fx-text-fill:#b91c1c;";
      case "GAS_LEAK" -> "-fx-font-weight:bold;-fx-text-fill:#c2410c;";
      case "EVAC_SOS" -> "-fx-font-weight:bold;-fx-text-fill:#be123c;";
      case "SECURITY" -> "-fx-font-weight:bold;-fx-text-fill:#6d28d9;";
      case "INFRASTRUCTURE" -> "-fx-font-weight:bold;-fx-text-fill:#b45309;";
      case "ALL_CLEAR" -> "-fx-font-weight:bold;-fx-text-fill:#15803d;";
      case "OFFSITE" -> "-fx-font-weight:bold;-fx-text-fill:#0e7490;";
      case "ADMIN_SECURITY" -> "-fx-font-weight:bold;-fx-text-fill:#334155;";
      default -> "";
    };
  }

  static String auditOutcomeCellStyle(AuditRow row) {
    if (row == null || row.outcome() == null) return "";
    return switch (row.outcome().toUpperCase(Locale.ROOT)) {
      case "OK" -> "-fx-font-weight:bold;-fx-text-fill:#15803d;-fx-alignment:CENTER;";
      case "FORBIDDEN", "DENIED", "FAILED" -> "-fx-font-weight:bold;-fx-text-fill:#b91c1c;-fx-alignment:CENTER;";
      case "PARTIAL", "TIMEOUT", "CONFLICT" -> "-fx-font-weight:bold;-fx-text-fill:#b45309;-fx-alignment:CENTER;";
      case "DUPLICATE" -> "-fx-text-fill:#64748b;-fx-alignment:CENTER;";
      default -> "-fx-alignment:CENTER;";
    };
  }

  static boolean isResetConfirmationValid(String input) {
    return "RESET".equals(input);
  }

  static String classifyHwTestOutcome(JsonNode res) {
    if (res == null || !res.isObject()) return "ERROR";
    if (res.path("ok").asBoolean(false)) {
      return res.path("passed").asBoolean(false) ? "PASS" : "FAIL";
    }
    String code = res.path("code").asText("");
    return switch (code) {
      case "DEVICE_OFFLINE" -> "OFFLINE";
      case "TIMEOUT" -> "TIMEOUT";
      case "HW_TEST_BLOCKED" -> "BLOCKED";
      default -> "FAIL";
    };
  }

  static String formatKy026Do(JsonNode node) {
    if (node == null || node.isNull() || node.isMissingNode()) return "—";
    if (node.isTextual()) {
      String s = node.asText("").trim().toUpperCase(Locale.ROOT);
      if ("LOW".equals(s) || "0".equals(s) || "FALSE".equals(s) || "FLAME".equals(s)) {
        return "LOW (FLAME)";
      }
      if ("HIGH".equals(s) || "1".equals(s) || "TRUE".equals(s) || "OK".equals(s)) {
        return "HIGH (OK)";
      }
      return s.isEmpty() ? "—" : s;
    }
    if (node.isBoolean()) {
      return node.asBoolean() ? "HIGH (OK)" : "LOW (FLAME)";
    }
    if (node.isNumber()) {
      return node.asInt(1) == 0 ? "LOW (FLAME)" : "HIGH (OK)";
    }
    return "—";
  }

  static String formatButtonState(JsonNode node) {
    if (node == null || node.isNull() || node.isMissingNode()) return "—";
    if (node.isBoolean()) {
      return node.asBoolean() ? "PRESSED" : "UP";
    }
    if (node.isTextual()) {
      String s = node.asText("").trim().toUpperCase(Locale.ROOT);
      if ("PRESSED".equals(s) || "LOW".equals(s) || "TRUE".equals(s) || "1".equals(s)) {
        return "PRESSED";
      }
      if ("UP".equals(s) || "RELEASED".equals(s) || "HIGH".equals(s) || "FALSE".equals(s) || "0".equals(s)) {
        return "UP";
      }
      return s.isEmpty() ? "—" : s;
    }
    if (node.isNumber()) {
      return node.asInt(1) == 0 ? "PRESSED" : "UP";
    }
    return "—";
  }

  static List<String> formatHwTelemetryLines(JsonNode details) {
    List<String> lines = new ArrayList<>();
    if (details == null || !details.isObject()) return lines;
    if (details.has("ky026Do") || details.has("ky026AoMv")) {
      String doStr = details.has("ky026Do") ? formatKy026Do(details.get("ky026Do")) : "—";
      String aoStr = details.has("ky026AoMv") ? (details.path("ky026AoMv").asInt() + " mV") : "—";
      lines.add("KY-026 Flame : DO=" + doStr + " | AO=" + aoStr);
    }
    if (details.has("mq2AoMv") || details.has("mq2BaselineMv") || details.has("mq2Available")) {
      StringBuilder mq = new StringBuilder("MQ-2 Gas     : ");
      mq.append("AO=").append(details.has("mq2AoMv") ? details.path("mq2AoMv").asInt() + " mV" : "—");
      if (details.has("mq2BaselineMv")) {
        mq.append(" | Base=").append(details.path("mq2BaselineMv").asInt()).append(" mV");
      }
      if (details.has("mq2DeltaMv")) {
        mq.append(" | Delta=").append(details.path("mq2DeltaMv").asInt()).append(" mV");
      }
      if (details.has("mq2Available")) {
        mq.append(" | Avail=").append(details.path("mq2Available").asBoolean() ? "YES" : "NO");
      }
      lines.add(mq.toString());
    }
    if (details.has("flashOk") || details.has("flashUsedBytes") || details.has("inboxCount")) {
      StringBuilder fl = new StringBuilder("LittleFS     : ");
      fl.append(details.path("flashOk").asBoolean(false) ? "OK" : "CHECK");
      if (details.has("flashUsedBytes") && details.has("flashTotalBytes")) {
        fl.append(" (").append(details.path("flashUsedBytes").asLong())
            .append(" / ").append(details.path("flashTotalBytes").asLong()).append(" B)");
      }
      if (details.has("inboxCount")) {
        fl.append(" | Inbox=").append(details.path("inboxCount").asInt());
      }
      lines.add(fl.toString());
    }
    if (details.has("rssiDbm") || details.has("freeHeap") || details.has("freePsram")) {
      StringBuilder sys = new StringBuilder("Wi-Fi / RAM  : ");
      boolean first = true;
      if (details.has("rssiDbm")) {
        sys.append("RSSI=").append(details.path("rssiDbm").asInt()).append(" dBm");
        first = false;
      }
      if (details.has("freeHeap")) {
        if (!first) sys.append(" | ");
        sys.append("Heap=").append(details.path("freeHeap").asLong()).append(" B");
        first = false;
      }
      if (details.has("freePsram")) {
        if (!first) sys.append(" | ");
        sys.append("PSRAM=").append(details.path("freePsram").asLong()).append(" B");
      }
      lines.add(sys.toString());
    }
    if (details.has("touchCalibrated") || details.has("btnAck") || details.has("btnSos") || details.has("btnBoot")) {
      StringBuilder io = new StringBuilder("Touch / Keys : ");
      boolean first = true;
      if (details.has("touchCalibrated")) {
        io.append("TouchCal=").append(details.path("touchCalibrated").asBoolean() ? "YES" : "NO");
        first = false;
      }
      if (details.has("btnAck") || details.has("btnSos") || details.has("btnBoot")) {
        if (!first) io.append(" | ");
        io.append("ACK=").append(formatButtonState(details.get("btnAck")))
            .append(" SOS=").append(formatButtonState(details.get("btnSos")))
            .append(" BOOT=").append(formatButtonState(details.get("btnBoot")));
      }
      lines.add(io.toString());
    }
    return lines;
  }

  static String formatHwTestReport(JsonNode res) {
    if (res == null || !res.isObject()) return "Không nhận được phản hồi từ máy chủ.";
    String outcome = classifyHwTestOutcome(res);
    StringBuilder sb = new StringBuilder();
    sb.append("Trạng thái   : ").append(outcome);
    if (!res.path("code").asText("").isBlank()) {
      sb.append(" [").append(res.path("code").asText()).append("]");
    }
    if (!res.path("component").asText("").isBlank()) {
      sb.append(" · Component=").append(res.path("component").asText());
    }
    if (res.has("durationMs")) {
      sb.append(" · ").append(res.path("durationMs").asInt()).append(" ms");
    }
    sb.append("\n");
    String summary = res.path("summary").asText("");
    if (summary.isBlank()) summary = res.path("message").asText("");
    if (!summary.isBlank()) {
      sb.append("Tóm tắt      : ").append(summary).append("\n");
    }
    JsonNode details = res.path("details");
    if (details.isObject()) {
      JsonNode items = details.path("items");
      if (items.isArray() && !items.isEmpty()) {
        sb.append("\n--- Checklist hạng mục ---\n");
        for (JsonNode it : items) {
          boolean p = it.path("passed").asBoolean(false);
          sb.append(p ? "[PASS] " : "[FAIL] ")
              .append(it.path("component").asText("?"))
              .append(" — ")
              .append(it.path("summary").asText(""))
              .append("\n");
        }
      }
      List<String> telemetry = formatHwTelemetryLines(details);
      if (!telemetry.isEmpty()) {
        sb.append("\n--- Telemetry phần cứng trực tiếp ---\n");
        for (String line : telemetry) {
          sb.append(line).append("\n");
        }
      }
    }
    return sb.toString().trim();
  }

  static boolean roleSupportsAutoGrant(String role) {
    return "SECURITY_OPERATOR".equals(role) || "FLOOR_MANAGER".equals(role);
  }

  static boolean roleRequiresFloorForAutoGrant(String role) {
    return "FLOOR_MANAGER".equals(role);
  }

  static Optional<String> validateOptionalSecret(String secret, String label) {
    if (secret == null || secret.isBlank()) return Optional.empty();
    if (secret.length() < MIN_SECRET_LEN || secret.length() > MAX_SECRET_LEN) {
      return Optional.of(label + " phải từ 8 đến 128 ký tự (hoặc để trống để tự sinh 1 lần).");
    }
    return Optional.empty();
  }

  static Optional<String> validateNewUserInput(String username, String role, String password,
                                               boolean autoGrant, Integer floorNumber) {
    String cleanUser = username == null ? "" : username.trim();
    if (!ACCOUNT_IDENT_RE.matcher(cleanUser).matches()) {
      return Optional.of("Username phải gồm 3–48 ký tự [A-Za-z0-9._-].");
    }
    if (role == null || !userRoleChoices().contains(role)) {
      return Optional.of("Vai trò không hợp lệ (SYSTEM_ADMIN, SECURITY_OPERATOR, FLOOR_MANAGER, EMPLOYEE).");
    }
    Optional<String> pwErr = validateOptionalSecret(password, "Mật khẩu");
    if (pwErr.isPresent()) return pwErr;
    if (autoGrant && roleRequiresFloorForAutoGrant(role)) {
      if (floorNumber == null || floorNumber < 1 || floorNumber > 10) {
        return Optional.of("FLOOR_MANAGER có auto-grant cần chọn tầng từ 1 đến 10.");
      }
    }
    return Optional.empty();
  }

  static Optional<String> validateDeviceEnrollInput(String deviceCode, Integer floorNumber,
                                                    String zoneCode, String customSecret) {
    String cleanCode = deviceCode == null ? "" : deviceCode.trim();
    if (!ACCOUNT_IDENT_RE.matcher(cleanCode).matches()) {
      return Optional.of("Mã thiết bị phải gồm 3–48 ký tự [A-Za-z0-9._-].");
    }
    if (floorNumber == null || floorNumber < 1 || floorNumber > 10) {
      return Optional.of("Tầng phải nằm trong khoảng 1–10.");
    }
    if (zoneCode == null || zoneCode.isBlank()) {
      return Optional.of("Hãy chọn Zone (A, B, C, D).");
    }
    return validateOptionalSecret(customSecret, "Secret thiết bị");
  }

  static String resolveEffectiveSecret(JsonNode reply, String submittedCustomSecret) {
    if (reply != null && reply.path("generated").asBoolean(false)) {
      return reply.path("oneTimeSecret").asText("");
    }
    return submittedCustomSecret == null ? "" : submittedCustomSecret;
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
    AuditFilterState af = captureAuditFilterState();
    long gen = adminRefreshGen.incrementAndGet();
    long devGen = adminDevicesGen.incrementAndGet();
    long audGen = adminAuditGen.incrementAndGet();
    bg.execute(() -> {
      try {
        JsonNode ov = s.adminOverview();
        JsonNode us = s.adminUsers();
        JsonNode gr = s.adminGrants();
        JsonNode dv = s.adminDevices(onlyEnabled, OperatorSession.DEFAULT_ADMIN_DEVICES_LIMIT, query, floor);
        JsonNode au = s.adminAudit(
            af.limit(), af.offset(), af.action(), af.outcome(),
            af.query(), af.fromIso(), af.toIso(),
            af.incidentType(), af.severity(), af.floorNumber(), af.excludeDuplicates());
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

  private AuditFilterState captureAuditFilterState() {
    FilterChoice preset = auditTimePresetBox == null ? null : auditTimePresetBox.getValue();
    FilterChoice inc = auditIncidentTypeBox == null ? null : auditIncidentTypeBox.getValue();
    FilterChoice sev = auditSeverityBox == null ? null : auditSeverityBox.getValue();
    return buildAuditFilterState(
        150, 0,
        auditActionBox == null ? "ALL" : auditActionBox.getValue(),
        auditOutcomeBox == null ? "ALL" : auditOutcomeBox.getValue(),
        auditSearchField == null ? null : auditSearchField.getText(),
        preset == null ? "ALL" : preset.code(),
        auditFromDatePicker == null ? null : auditFromDatePicker.getValue(),
        auditToDatePicker == null ? null : auditToDatePicker.getValue(),
        LocalDate.now(), ZoneId.systemDefault(),
        inc == null ? "ALL" : inc.code(),
        sev == null ? "ALL" : sev.code(),
        auditFloorFilterBox == null ? AUDIT_FLOOR_ALL_LABEL : auditFloorFilterBox.getValue(),
        auditExcludeDupBox != null && auditExcludeDupBox.isSelected());
  }

  private void resetAuditFilters() {
    resettingAuditFilters = true;
    try {
      if (auditSearchDebounce != null) auditSearchDebounce.stop();
      if (auditSearchField != null) auditSearchField.clear();
      if (auditTimePresetBox != null && !auditTimePresetBox.getItems().isEmpty()) {
        auditTimePresetBox.setValue(auditTimePresetBox.getItems().get(0));
      }
      if (auditFromDatePicker != null) {
        auditFromDatePicker.setValue(null);
        auditFromDatePicker.setDisable(true);
      }
      if (auditToDatePicker != null) {
        auditToDatePicker.setValue(null);
        auditToDatePicker.setDisable(true);
      }
      if (auditIncidentTypeBox != null && !auditIncidentTypeBox.getItems().isEmpty()) {
        auditIncidentTypeBox.setValue(auditIncidentTypeBox.getItems().get(0));
      }
      if (auditSeverityBox != null && !auditSeverityBox.getItems().isEmpty()) {
        auditSeverityBox.setValue(auditSeverityBox.getItems().get(0));
      }
      if (auditFloorFilterBox != null) auditFloorFilterBox.setValue(AUDIT_FLOOR_ALL_LABEL);
      if (auditActionBox != null) auditActionBox.setValue("ALL");
      if (auditOutcomeBox != null) auditOutcomeBox.setValue("ALL");
      if (auditExcludeDupBox != null) auditExcludeDupBox.setSelected(false);
    } finally {
      resettingAuditFilters = false;
    }
    refreshAdminAudit();
  }

  private void exportAuditCsv() {
    List<AuditRow> rows = List.copyOf(auditData);
    if (rows.isEmpty()) {
      setFeedback(adminFeedback, "Không có dữ liệu nhật ký kiểm toán để xuất CSV.", "#fbbf24");
      return;
    }
    String csv = buildAuditCsv(rows);
    int count = rows.size();
    if (primaryStage != null) {
      try {
        FileChooser fc = new FileChooser();
        fc.setTitle("Xuất Nhật ký kiểm toán (CSV)");
        fc.setInitialFileName("aegis-audit-" + LocalDate.now() + ".csv");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV (*.csv)", "*.csv"));
        File target = fc.showSaveDialog(primaryStage);
        if (target == null) {
          setFeedback(adminFeedback, "Đã hủy xuất tệp CSV.", TEXT_MUTED);
          return;
        }
        Path targetPath = target.toPath();
        bg.execute(() -> {
          try {
            Files.writeString(targetPath, "\uFEFF" + csv, StandardCharsets.UTF_8);
            Platform.runLater(() -> setFeedback(adminFeedback,
                "Đã xuất " + count + " dòng nhật ký kiểm toán ra " + targetPath.getFileName(), "#4ade80"));
          } catch (Exception ex) {
            Platform.runLater(() -> copyAuditCsvToClipboardFallback(csv, count, ex.getMessage()));
          }
        });
        return;
      } catch (Exception ex) {
        copyAuditCsvToClipboardFallback(csv, count, ex.getMessage());
        return;
      }
    }
    copyAuditCsvToClipboardFallback(csv, count, null);
  }

  private void copyAuditCsvToClipboardFallback(String csv, int count, String reason) {
    ClipboardContent cc = new ClipboardContent();
    cc.putString(csv);
    Clipboard.getSystemClipboard().setContent(cc);
    String suffix = (reason == null || reason.isBlank()) ? "" : (" (" + reason + ")");
    setFeedback(adminFeedback, "Đã sao chép " + count + " dòng nhật ký CSV vào clipboard" + suffix + ".", "#4ade80");
  }

  private void bindAuditSeverityBadgeClick(Label badge, String severityCode) {
    badge.setCursor(javafx.scene.Cursor.HAND);
    badge.setOnMouseClicked(e -> {
      if (auditSeverityBox == null) return;
      FilterChoice current = auditSeverityBox.getValue();
      String targetCode = (current != null && severityCode.equals(current.code())) ? "ALL" : severityCode;
      for (FilterChoice choice : auditSeverityBox.getItems()) {
        if (targetCode.equals(choice.code())) {
          auditSeverityBox.setValue(choice);
          break;
        }
      }
    });
  }

  private void refreshAdminAudit() {
    OperatorSession s = session;
    if (s == null || !s.isAdmin()) return;
    AuditFilterState af = captureAuditFilterState();
    long audGen = adminAuditGen.incrementAndGet();
    bg.execute(() -> {
      try {
        JsonNode au = s.adminAudit(
            af.limit(), af.offset(), af.action(), af.outcome(),
            af.query(), af.fromIso(), af.toIso(),
            af.incidentType(), af.severity(), af.floorNumber(), af.excludeDuplicates());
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
    UserRow prev = usersTable == null ? null : usersTable.getSelectionModel().getSelectedItem();
    String prevId = prev == null ? null : prev.userId();
    List<UserRow> rows = new ArrayList<>();
    List<String> grantCandidates = new ArrayList<>();
    for (JsonNode u : res.path("users")) {
      String uname = u.path("username").asText();
      String urole = u.path("role").asText();
      rows.add(new UserRow(u.path("userId").asText(), uname,
          urole, u.path("enabled").asBoolean(), u.path("createdAt").asText()));
      if (roleSupportsAutoGrant(urole) || "SYSTEM_ADMIN".equals(urole)) {
        grantCandidates.add(uname);
      }
    }
    usersData.setAll(rows);
    if (usersTable != null) {
      int idx = findIndexById(usersData, UserRow::userId, prevId);
      if (idx >= 0) usersTable.getSelectionModel().select(idx);
    }
    if (grantUserBox != null && !grantCandidates.isEmpty()) {
      String typed = grantUserBox.getEditor().getText();
      grantUserBox.setItems(FXCollections.observableArrayList(grantCandidates));
      if (typed != null && !typed.isBlank()) {
        grantUserBox.getEditor().setText(typed);
      }
    }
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
    DeviceRow prev = devicesTable == null ? null : devicesTable.getSelectionModel().getSelectedItem();
    String prevId = prev == null ? null : prev.deviceId();
    List<DeviceRow> rows = new ArrayList<>();
    for (JsonNode d : res.path("devices")) {
      rows.add(new DeviceRow(d.path("deviceId").asText(), d.path("deviceCode").asText(),
          Integer.toString(d.path("floorNumber").asInt()), d.path("zoneCode").asText(),
          d.path("zoneLabel").asText(), d.path("enabled").asBoolean(),
          d.path("online").asBoolean(), d.path("enrolledAt").asText()));
    }
    devicesData.setAll(rows);
    if (devicesTable != null) {
      int idx = findIndexById(devicesData, DeviceRow::deviceId, prevId);
      if (idx >= 0) devicesTable.getSelectionModel().select(idx);
    }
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
    if (res != null && res.isObject() && !res.path("ok").asBoolean(true)) {
      setFeedback(adminFeedback, "Lỗi lọc nhật ký [" + res.path("code").asText("ERROR") + "]: "
          + res.path("message").asText(""), "#f87171");
      return;
    }
    List<AuditRow> rows = parseAuditRows(res);
    auditData.setAll(rows);
    AuditSeveritySummary sum = extractAuditSeveritySummary(res, rows);
    if (auditTotalBadge != null) {
      String totalText = sum.totalMatched() > sum.shownCount()
          ? ("Tổng khớp: " + sum.totalMatched() + " (hiện " + sum.shownCount() + ")")
          : ("Tổng khớp: " + sum.totalMatched());
      auditTotalBadge.setText(totalText);
    }
    if (auditCritBadge != null) auditCritBadge.setText("CRITICAL: " + sum.critical());
    if (auditEmergBadge != null) auditEmergBadge.setText("EMERGENCY: " + sum.emergency());
    if (auditWarnBadge != null) auditWarnBadge.setText("WARNING: " + sum.warning());
    if (auditInfoBadge != null) auditInfoBadge.setText("INFO: " + sum.info());
  }

  private void openResetDatabaseDialog() {
    OperatorSession s = session;
    if (s == null || !s.isAdmin()) return;

    ToggleGroup modeGroup = new ToggleGroup();
    RadioButton factoryRb = noMnemonicRadio(
        "FACTORY — Đưa về mặc định ban đầu (4 user mẫu, toàn bộ thiết bị sạch, xóa lịch sử)", modeGroup);
    factoryRb.setSelected(true);
    RadioButton historyRb = noMnemonicRadio(
        "HISTORY_ONLY — Chỉ xóa lịch sử (Alerts, Incidents, SOS, Metrics, Audit), giữ user & thiết bị", modeGroup);

    TextField confirmField = styledField("", 300);
    confirmField.setPromptText("Nhập chính xác RESET để xác nhận");

    Label errLabel = dialogNote("", "#f87171");
    Button confirmBtn = accentBtn("Xác nhận xóa sạch DB", "#dc2626");
    confirmBtn.setDisable(true);
    Button cancelBtn = accentBtn("Hủy", "#475569");

    confirmField.textProperty().addListener((obs, oldVal, newVal) ->
        confirmBtn.setDisable(!isResetConfirmationValid(newVal)));

    HBox buttons = new HBox(8, confirmBtn, cancelBtn);
    buttons.setAlignment(Pos.CENTER_RIGHT);

    VBox body = new VBox(12,
        dialogHeading("Xóa sạch Database để Demo lại (ADMIN_DB_RESET)"),
        dialogNote("⚠ Hành động không thể hoàn tác. Server sẽ xóa nguyên tử trong 1 transaction, "
            + "giữ nguyên trigger append-only và tạo bản ghi SHA-256 genesis DB_RESET (seq=1).", "#fbbf24"),
        fixedLabel("Chế độ xóa:"),
        factoryRb,
        historyRb,
        fixedLabel("Xác nhận an toàn (gõ chính xác RESET):"),
        confirmField,
        errLabel,
        buttons);
    body.setPrefWidth(560);

    Stage dlg = createModalDialog("Xóa sạch DB (Demo lại)", body);
    cancelBtn.setOnAction(e -> dlg.close());
    confirmBtn.setOnAction(e -> {
      if (!isResetConfirmationValid(confirmField.getText())) return;
      String mode = factoryRb.isSelected() ? "FACTORY" : "HISTORY_ONLY";
      confirmBtn.setDisable(true);
      errLabel.setText("Đang thực thi ADMIN_DB_RESET (" + mode + ") qua TLS...");
      errLabel.setStyle("-fx-text-fill:#93c5fd;-fx-font-size:12;");
      bg.execute(() -> {
        try {
          JsonNode r = s.resetDatabase(mode, "RESET");
          Platform.runLater(() -> {
            if (r.path("ok").asBoolean(false)) {
              dlg.close();
              clearLiveCommandStateAfterReset();
              String head = r.path("auditHeadHash").asText("");
              String shortHead = head.length() > 12 ? head.substring(0, 12) : head;
              setFeedback(adminFeedback, "Đã xóa sạch DB (" + r.path("mode").asText(mode) + ") · "
                  + r.path("usersCount").asInt() + " users · "
                  + r.path("devicesCount").asInt() + " devices · auditHead=" + shortHead, "#4ade80");
              showDbResetResultDialog(r);
              if (session == s && s.isOpen()) {
                refreshAdminAll();
                pollLive();
              }
            } else {
              confirmBtn.setDisable(!isResetConfirmationValid(confirmField.getText()));
              errLabel.setText("[" + r.path("code").asText("ERROR") + "] " + r.path("message").asText());
              errLabel.setStyle("-fx-text-fill:#f87171;-fx-font-size:12;-fx-font-weight:bold;");
            }
          });
        } catch (Exception ex) {
          Platform.runLater(() -> {
            confirmBtn.setDisable(!isResetConfirmationValid(confirmField.getText()));
            errLabel.setText("Lỗi kết nối: " + ex.getMessage());
            errLabel.setStyle("-fx-text-fill:#f87171;-fx-font-size:12;-fx-font-weight:bold;");
          });
        }
      });
    });
    dlg.show();
  }

  private void clearLiveCommandStateAfterReset() {
    activeAlerts.clear();
    unconfirmed.clear();
    publishedScopes.clear();
    sosRows.clear();
    if (alertIdField != null) alertIdField.clear();
    if (statTargeted != null) statTargeted.setText("Mục tiêu\n0");
    if (statReceived != null) statReceived.setText("Máy đã nhận\n0");
    if (statAcked != null) statAcked.setText("Người xác nhận\n0");
    if (statFailed != null) statFailed.setText("Thất bại\n0");
    if (rollCallListLabel != null) rollCallListLabel.setText(rollCallHeading("ACTIVE"));
    if (sosTab != null) sosTab.setText("2. Báo cáo SOS (0)");
    if (cmdFeedback != null) {
      setFeedback(cmdFeedback, "Database đã được làm sạch (ADMIN_DB_RESET) — sẵn sàng cho phiên demo mới.", "#4ade80");
    }
  }

  private void showDbResetResultDialog(JsonNode res) {
    TextArea summary = new TextArea(
        "Chế độ (Mode)   : " + res.path("mode").asText() + "\n"
            + "Users           : " + res.path("usersCount").asInt() + "\n"
            + "Devices         : " + res.path("devicesCount").asInt() + "\n"
            + "Active Alerts   : " + res.path("activeAlerts").asInt() + "\n"
            + "Audit ID        : " + res.path("auditId").asText() + "\n"
            + "Audit Head Hash : " + res.path("auditHeadHash").asText() + "\n"
            + "Thông báo       : " + res.path("message").asText("Database reset complete"));
    summary.setEditable(false);
    summary.setWrapText(true);
    summary.setPrefRowCount(7);
    summary.setStyle("-fx-font-family:monospace;");

    Button closeBtn = accentBtn("Đóng", "#475569");
    HBox footer = new HBox(closeBtn);
    footer.setAlignment(Pos.CENTER_RIGHT);

    VBox body = new VBox(10,
        dialogHeading("Đã xóa sạch Database thành công"),
        dialogNote("Chuỗi kiểm toán SHA-256 bắt đầu lại hợp lệ (VALID 1/1) và Dashboard 3D đã nhận STATUS_SNAPSHOT mới.", "#4ade80"),
        summary,
        footer);
    body.setPrefWidth(540);

    Stage dlg = createModalDialog("Kết quả xóa sạch Database", body);
    closeBtn.setOnAction(e -> dlg.close());
    dlg.show();
  }

  private void openDeviceHwTestDialog() {
    OperatorSession s = session;
    if (s == null || !s.isAdmin()) return;
    DeviceRow sel = devicesTable.getSelectionModel().getSelectedItem();
    if (sel == null) {
      setFeedback(adminFeedback, "Hãy chọn một thiết bị ONLINE trong bảng Thiết bị trước khi Test mạch Board.", "#fbbf24");
      return;
    }
    if (!sel.online()) {
      setFeedback(adminFeedback, "Thiết bị " + sel.deviceCode()
          + " hiện đang offline — cần thiết bị ONLINE để chạy Test mạch Board.", "#fbbf24");
      return;
    }

    AtomicBoolean inFlight = new AtomicBoolean(false);
    AtomicBoolean closed = new AtomicBoolean(false);
    List<Button> allActionBtns = new ArrayList<>();

    Label statusBadge = new Label("SẴN SÀNG");
    statusBadge.setMnemonicParsing(false);
    statusBadge.setStyle("-fx-background-color:#334155;-fx-text-fill:white;-fx-font-weight:bold;-fx-padding:4 10;-fx-background-radius:6;");
    Label summaryLbl = dialogNote("Chọn hạng mục bên trên để gửi lệnh DEVICE_HW_TEST trực tiếp tới board qua TLS.", TEXT_MUTED);
    TextArea reportArea = new TextArea("Chưa chạy bài kiểm tra nào.");
    reportArea.setEditable(false);
    reportArea.setWrapText(true);
    reportArea.setPrefRowCount(11);
    reportArea.setStyle("-fx-font-family:monospace;-fx-font-size:12;");

    java.util.function.Consumer<String> runComponent = component -> {
      if (!inFlight.compareAndSet(false, true)) return;
      for (Button b : allActionBtns) b.setDisable(true);
      statusBadge.setText("ĐANG CHẠY · " + component);
      statusBadge.setStyle("-fx-background-color:#1d4ed8;-fx-text-fill:white;-fx-font-weight:bold;-fx-padding:4 10;-fx-background-radius:6;");
      summaryLbl.setText("Đang chờ phản hồi phần cứng từ " + sel.deviceCode() + " (tối đa 12s)...");
      summaryLbl.setStyle("-fx-text-fill:#93c5fd;-fx-font-size:12;");
      bg.execute(() -> {
        try {
          JsonNode r = s.runDeviceHwTest(sel.deviceCode(), component, 1500);
          Platform.runLater(() -> {
            inFlight.set(false);
            if (closed.get()) return;
            for (Button b : allActionBtns) b.setDisable(false);
            String outcome = classifyHwTestOutcome(r);
            String badgeColor = switch (outcome) {
              case "PASS" -> "#15803d";
              case "OFFLINE", "TIMEOUT" -> "#d97706";
              default -> "#b91c1c";
            };
            statusBadge.setText(outcome + " · " + component);
            statusBadge.setStyle("-fx-background-color:" + badgeColor
                + ";-fx-text-fill:white;-fx-font-weight:bold;-fx-padding:4 10;-fx-background-radius:6;");
            String msg = r.path("summary").asText(r.path("message").asText(outcome));
            summaryLbl.setText(msg);
            summaryLbl.setStyle("-fx-text-fill:" + ("PASS".equals(outcome) ? "#4ade80" : "#fbbf24")
                + ";-fx-font-size:12;-fx-font-weight:bold;");
            reportArea.setText(formatHwTestReport(r));
            setFeedback(adminFeedback, "HW Test " + sel.deviceCode() + " [" + component + "]: " + outcome
                + (msg.isBlank() ? "" : " — " + msg), "PASS".equals(outcome) ? "#4ade80" : "#fbbf24");
          });
        } catch (Exception ex) {
          Platform.runLater(() -> {
            inFlight.set(false);
            if (closed.get()) return;
            for (Button b : allActionBtns) b.setDisable(false);
            statusBadge.setText("ERROR · " + component);
            statusBadge.setStyle("-fx-background-color:#b91c1c;-fx-text-fill:white;-fx-font-weight:bold;-fx-padding:4 10;-fx-background-radius:6;");
            summaryLbl.setText("Lỗi kết nối: " + ex.getMessage());
            summaryLbl.setStyle("-fx-text-fill:#f87171;-fx-font-size:12;-fx-font-weight:bold;");
            reportArea.setText("Lỗi gửi DEVICE_HW_TEST: " + ex.getMessage());
          });
        }
      });
    };

    Button autoAllBtn = accentBtn("▶ Chạy Auto-Test All (ALL)", "#16a34a");
    autoAllBtn.setMaxWidth(Double.MAX_VALUE);
    autoAllBtn.setOnAction(e -> runComponent.accept("ALL"));
    allActionBtns.add(autoAllBtn);

    String[][] parts = {
        {"LED Đỏ (LED_RED)", "LED_RED", "#dc2626"},
        {"LED Vàng (LED_YELLOW)", "LED_YELLOW", "#ca8a04"},
        {"LED Xanh (LED_GREEN)", "LED_GREEN", "#16a34a"},
        {"3 LED tuần tự (LED_ALL)", "LED_ALL", "#0284c7"},
        {"LED RGB (RGB)", "RGB", "#7c3aed"},
        {"Còi Buzzer (BUZZER)", "BUZZER", "#ea580c"},
        {"Màn hình TFT (TFT)", "TFT", "#0891b2"},
        {"Cảm ứng (TOUCH)", "TOUCH", "#2563eb"},
        {"Nút nhấn (BUTTONS)", "BUTTONS", "#4f46e5"},
        {"Cảm biến Lửa/Gas (SENSORS)", "SENSORS", "#b45309"},
        {"Flash & Wi-Fi (FLASH)", "FLASH", "#0f766e"},
        {"Thoát test (EXIT)", "EXIT", "#475569"}
    };

    GridPane partGrid = new GridPane();
    partGrid.setHgap(8);
    partGrid.setVgap(8);
    for (int i = 0; i < parts.length; i++) {
      String label = parts[i][0];
      String comp = parts[i][1];
      String color = parts[i][2];
      Button b = accentBtn(label, color);
      b.setMaxWidth(Double.MAX_VALUE);
      GridPane.setHgrow(b, Priority.ALWAYS);
      b.setOnAction(e -> runComponent.accept(comp));
      allActionBtns.add(b);
      partGrid.add(b, i % 3, i / 3);
    }

    HBox statusRow = new HBox(10, statusBadge, summaryLbl);
    statusRow.setAlignment(Pos.CENTER_LEFT);

    Button closeBtn = accentBtn("Đóng", "#475569");
    HBox footer = new HBox(closeBtn);
    footer.setAlignment(Pos.CENTER_RIGHT);

    VBox body = new VBox(12,
        dialogHeading("Test mạch Board từ xa (DEVICE_HW_TEST) — " + sel.deviceCode()),
        dialogNote("Vị trí: Tầng " + sel.floor() + " · " + sel.zone()
            + (sel.label().isBlank() ? "" : " (" + sel.label() + ")")
            + " · Ưu tiên WARNING (cảnh báo khẩn cấp luôn tự động ngắt test).", TEXT_MUTED),
        autoAllBtn,
        partGrid,
        statusRow,
        reportArea,
        footer);
    body.setPrefWidth(640);

    Stage dlg = createModalDialog("Test mạch Board — " + sel.deviceCode(), body);
    dlg.setOnHidden(ev -> closed.set(true));
    closeBtn.setOnAction(e -> dlg.close());
    dlg.show();
  }

  private static RadioButton noMnemonicRadio(String text, ToggleGroup group) {
    RadioButton rb = new RadioButton(text);
    rb.setMnemonicParsing(false);
    rb.setToggleGroup(group);
    rb.setWrapText(true);
    rb.setStyle("-fx-text-fill:" + TEXT_MAIN + ";-fx-font-size:12;");
    return rb;
  }

  private void openCreateUserDialog() {
    OperatorSession s = session;
    if (s == null || !s.isAdmin()) return;

    TextField usernameField = styledField("", 280);
    usernameField.setPromptText("3–48 ký tự [A-Za-z0-9._-] (vd: floor4, secops2)");
    ComboBox<String> roleBox = new ComboBox<>(FXCollections.observableArrayList(userRoleChoices()));
    roleBox.setValue("FLOOR_MANAGER");
    roleBox.setMaxWidth(Double.MAX_VALUE);

    PasswordField passwordField = new PasswordField();
    passwordField.setPromptText("Tùy chọn (≥ 8 ký tự) — để trống để tự sinh 1 lần");
    passwordField.setPrefWidth(280);

    CheckBox autoGrantBox = noMnemonicCheckBox("Tự động cấp quyền PUBLISH (auto-grant)");
    autoGrantBox.setSelected(true);
    autoGrantBox.setStyle("-fx-text-fill:" + TEXT_MAIN + ";");

    ComboBox<String> floorSelector = new ComboBox<>(FXCollections.observableArrayList(
        "1", "2", "3", "4", "5", "6", "7", "8", "9", "10"));
    floorSelector.setValue("5");
    floorSelector.setMaxWidth(Double.MAX_VALUE);
    Label floorLbl = fixedLabel("Tầng (Floor Manager):");

    Runnable syncGrantControls = () -> {
      String role = roleBox.getValue();
      boolean supports = roleSupportsAutoGrant(role);
      autoGrantBox.setDisable(!supports);
      if (!supports) autoGrantBox.setSelected(false);
      boolean needsFloor = supports && autoGrantBox.isSelected() && roleRequiresFloorForAutoGrant(role);
      floorSelector.setDisable(!needsFloor);
      floorLbl.setDisable(!needsFloor);
    };
    roleBox.setOnAction(e -> {
      if (roleSupportsAutoGrant(roleBox.getValue())) autoGrantBox.setSelected(true);
      syncGrantControls.run();
    });
    autoGrantBox.setOnAction(e -> syncGrantControls.run());
    syncGrantControls.run();

    Label errLabel = dialogNote("", "#f87171");
    Button submitBtn = accentBtn("Tạo tài khoản", "#16a34a");
    Button cancelBtn = accentBtn("Hủy", "#475569");

    GridPane form = new GridPane();
    form.setHgap(10);
    form.setVgap(10);
    form.add(fixedLabel("Username:"), 0, 0); form.add(usernameField, 1, 0);
    form.add(fixedLabel("Vai trò (Role):"), 0, 1); form.add(roleBox, 1, 1);
    form.add(fixedLabel("Mật khẩu:"), 0, 2); form.add(passwordField, 1, 2);
    form.add(autoGrantBox, 1, 3);
    form.add(floorLbl, 0, 4); form.add(floorSelector, 1, 4);

    HBox buttons = new HBox(8, submitBtn, cancelBtn);
    buttons.setAlignment(Pos.CENTER_RIGHT);

    VBox body = new VBox(12,
        dialogHeading("Tạo tài khoản mới (ADMIN_USER_CREATE)"),
        dialogNote("Tài khoản mới được băm Argon2id và ghi nhật ký kiểm toán Hash-Chain.", TEXT_MUTED),
        form, errLabel, buttons);
    body.setPrefWidth(480);

    Stage dlg = createModalDialog("Tạo tài khoản mới", body);
    dlg.setOnHidden(ev -> passwordField.clear());
    cancelBtn.setOnAction(e -> dlg.close());
    submitBtn.setOnAction(e -> {
      String uname = usernameField.getText().trim();
      String role = roleBox.getValue();
      String pw = passwordField.getText();
      boolean autoGrant = roleSupportsAutoGrant(role) && autoGrantBox.isSelected();
      Integer floorNum = (autoGrant && roleRequiresFloorForAutoGrant(role))
          ? Integer.valueOf(floorSelector.getValue()) : null;
      Optional<String> validation = validateNewUserInput(uname, role, pw, autoGrant, floorNum);
      if (validation.isPresent()) {
        errLabel.setText(validation.get());
        errLabel.setStyle("-fx-text-fill:#f87171;-fx-font-size:12;-fx-font-weight:bold;");
        return;
      }
      submitBtn.setDisable(true);
      errLabel.setText("Đang tạo tài khoản qua TLS...");
      errLabel.setStyle("-fx-text-fill:#93c5fd;-fx-font-size:12;");
      bg.execute(() -> {
        try {
          JsonNode r = s.createUser(uname, role, pw.isBlank() ? null : pw, autoGrant, floorNum);
          Platform.runLater(() -> {
            if (r.path("ok").asBoolean(false)) {
              dlg.close();
              boolean generated = r.path("generated").asBoolean(false);
              String otp = r.path("oneTimePassword").asText("");
              boolean hasGrant = r.has("grant") && !r.path("grant").isNull();
              setFeedback(adminFeedback, "Đã tạo tài khoản " + uname + " (" + role + ")"
                  + (hasGrant ? " kèm quyền PUBLISH." : "."), "#4ade80");
              refreshAdminAll();
              if (generated && !otp.isBlank()) {
                showOneTimePasswordDialog("Tạo tài khoản thành công", uname, role, otp, hasGrant);
              }
            } else {
              submitBtn.setDisable(false);
              errLabel.setText("[" + r.path("code").asText("ERROR") + "] " + r.path("message").asText());
              errLabel.setStyle("-fx-text-fill:#f87171;-fx-font-size:12;-fx-font-weight:bold;");
            }
          });
        } catch (Exception ex) {
          Platform.runLater(() -> {
            submitBtn.setDisable(false);
            errLabel.setText("Lỗi kết nối: " + ex.getMessage());
            errLabel.setStyle("-fx-text-fill:#f87171;-fx-font-size:12;-fx-font-weight:bold;");
          });
        }
      });
    });
    dlg.show();
  }

  private void openUpdateUserRoleDialog() {
    OperatorSession s = session;
    if (s == null || !s.isAdmin()) return;
    UserRow sel = usersTable.getSelectionModel().getSelectedItem();
    if (sel == null) {
      setFeedback(adminFeedback, "Hãy chọn một tài khoản trong bảng Người dùng trước khi đổi quyền.", "#fbbf24");
      return;
    }

    ComboBox<String> roleBox = new ComboBox<>(FXCollections.observableArrayList(userRoleChoices()));
    roleBox.setValue(userRoleChoices().contains(sel.role()) ? sel.role() : "EMPLOYEE");
    roleBox.setMaxWidth(Double.MAX_VALUE);

    CheckBox autoGrantBox = noMnemonicCheckBox("Tự động cấp quyền PUBLISH phù hợp (auto-grant)");
    autoGrantBox.setSelected(roleSupportsAutoGrant(roleBox.getValue()));
    autoGrantBox.setStyle("-fx-text-fill:" + TEXT_MAIN + ";");

    ComboBox<String> floorSelector = new ComboBox<>(FXCollections.observableArrayList(
        "1", "2", "3", "4", "5", "6", "7", "8", "9", "10"));
    floorSelector.setValue("5");
    floorSelector.setMaxWidth(Double.MAX_VALUE);
    Label floorLbl = fixedLabel("Tầng (Floor Manager):");

    Runnable syncGrantControls = () -> {
      String role = roleBox.getValue();
      boolean supports = roleSupportsAutoGrant(role);
      autoGrantBox.setDisable(!supports);
      if (!supports) autoGrantBox.setSelected(false);
      boolean needsFloor = supports && autoGrantBox.isSelected() && roleRequiresFloorForAutoGrant(role);
      floorSelector.setDisable(!needsFloor);
      floorLbl.setDisable(!needsFloor);
    };
    roleBox.setOnAction(e -> {
      if (roleSupportsAutoGrant(roleBox.getValue())) autoGrantBox.setSelected(true);
      syncGrantControls.run();
    });
    autoGrantBox.setOnAction(e -> syncGrantControls.run());
    syncGrantControls.run();

    Label errLabel = dialogNote("", "#f87171");
    Button submitBtn = accentBtn("Cập nhật quyền", "#2563eb");
    Button cancelBtn = accentBtn("Hủy", "#475569");

    GridPane form = new GridPane();
    form.setHgap(10);
    form.setVgap(10);
    Label targetVal = new Label(sel.username() + " (hiện tại: " + sel.role() + ")");
    targetVal.setMnemonicParsing(false);
    targetVal.setStyle("-fx-text-fill:" + TEXT_MAIN + ";-fx-font-weight:bold;");
    form.add(fixedLabel("Tài khoản:"), 0, 0); form.add(targetVal, 1, 0);
    form.add(fixedLabel("Vai trò mới:"), 0, 1); form.add(roleBox, 1, 1);
    form.add(autoGrantBox, 1, 2);
    form.add(floorLbl, 0, 3); form.add(floorSelector, 1, 3);

    HBox buttons = new HBox(8, submitBtn, cancelBtn);
    buttons.setAlignment(Pos.CENTER_RIGHT);

    VBox body = new VBox(12,
        dialogHeading("Đổi quyền tài khoản (ADMIN_USER_UPDATE_ROLE)"),
        dialogNote("Quyền PUBLISH không tương thích với vai trò mới sẽ tự động thu hồi và phiên đang mở sẽ bị ngắt kết nối.", "#fbbf24"),
        form, errLabel, buttons);
    body.setPrefWidth(480);

    Stage dlg = createModalDialog("Đổi quyền tài khoản", body);
    cancelBtn.setOnAction(e -> dlg.close());
    submitBtn.setOnAction(e -> {
      String newRole = roleBox.getValue();
      boolean autoGrant = roleSupportsAutoGrant(newRole) && autoGrantBox.isSelected();
      Integer floorNum = (autoGrant && roleRequiresFloorForAutoGrant(newRole))
          ? Integer.valueOf(floorSelector.getValue()) : null;
      submitBtn.setDisable(true);
      errLabel.setText("Đang cập nhật quyền qua TLS...");
      errLabel.setStyle("-fx-text-fill:#93c5fd;-fx-font-size:12;");
      bg.execute(() -> {
        try {
          JsonNode r = s.updateUserRole(sel.username(), newRole, autoGrant, floorNum);
          Platform.runLater(() -> {
            if (r.path("ok").asBoolean(false)) {
              dlg.close();
              setFeedback(adminFeedback, "Đã đổi quyền " + sel.username() + ": "
                  + r.path("oldRole").asText(sel.role()) + " → " + newRole
                  + " (thu hồi " + r.path("clearedGrants").asInt() + " grant cũ).", "#4ade80");
              refreshAdminAll();
            } else {
              submitBtn.setDisable(false);
              errLabel.setText("[" + r.path("code").asText("ERROR") + "] " + r.path("message").asText());
              errLabel.setStyle("-fx-text-fill:#f87171;-fx-font-size:12;-fx-font-weight:bold;");
            }
          });
        } catch (Exception ex) {
          Platform.runLater(() -> {
            submitBtn.setDisable(false);
            errLabel.setText("Lỗi kết nối: " + ex.getMessage());
            errLabel.setStyle("-fx-text-fill:#f87171;-fx-font-size:12;-fx-font-weight:bold;");
          });
        }
      });
    });
    dlg.show();
  }

  private void openResetPasswordDialog() {
    OperatorSession s = session;
    if (s == null || !s.isAdmin()) return;
    UserRow sel = usersTable.getSelectionModel().getSelectedItem();
    if (sel == null) {
      setFeedback(adminFeedback, "Hãy chọn một tài khoản trong bảng Người dùng trước khi đặt lại mật khẩu.", "#fbbf24");
      return;
    }

    PasswordField passwordField = new PasswordField();
    passwordField.setPromptText("Mật khẩu mới (≥ 8 ký tự) — để trống để tự sinh 1 lần");
    passwordField.setPrefWidth(290);

    boolean isSelf = sel.username().equals(s.username());
    Label errLabel = dialogNote("", "#f87171");
    Button submitBtn = accentBtn("Đặt lại mật khẩu", "#7c3aed");
    Button cancelBtn = accentBtn("Hủy", "#475569");

    GridPane form = new GridPane();
    form.setHgap(10);
    form.setVgap(10);
    Label targetVal = new Label(sel.username() + " (" + sel.role() + ")");
    targetVal.setMnemonicParsing(false);
    targetVal.setStyle("-fx-text-fill:" + TEXT_MAIN + ";-fx-font-weight:bold;");
    form.add(fixedLabel("Tài khoản:"), 0, 0); form.add(targetVal, 1, 0);
    form.add(fixedLabel("Mật khẩu mới:"), 0, 1); form.add(passwordField, 1, 1);

    HBox buttons = new HBox(8, submitBtn, cancelBtn);
    buttons.setAlignment(Pos.CENTER_RIGHT);

    VBox body = new VBox(12,
        dialogHeading("Đặt lại mật khẩu (ADMIN_USER_RESET_PASSWORD)"),
        dialogNote(isSelf
            ? "⚠ Bạn đang đặt lại mật khẩu của chính tài khoản đang đăng nhập — phiên TLS hiện tại sẽ tự đóng sau khi hoàn tất."
            : "Mọi phiên đang đăng nhập của tài khoản này sẽ bị ngắt kết nối tức thì.", "#fbbf24"),
        form, errLabel, buttons);
    body.setPrefWidth(480);

    Stage dlg = createModalDialog("Đặt lại mật khẩu", body);
    dlg.setOnHidden(ev -> passwordField.clear());
    cancelBtn.setOnAction(e -> dlg.close());
    submitBtn.setOnAction(e -> {
      String pw = passwordField.getText();
      Optional<String> validation = validateOptionalSecret(pw, "Mật khẩu mới");
      if (validation.isPresent()) {
        errLabel.setText(validation.get());
        errLabel.setStyle("-fx-text-fill:#f87171;-fx-font-size:12;-fx-font-weight:bold;");
        return;
      }
      submitBtn.setDisable(true);
      errLabel.setText("Đang đặt lại mật khẩu qua TLS...");
      errLabel.setStyle("-fx-text-fill:#93c5fd;-fx-font-size:12;");
      bg.execute(() -> {
        try {
          JsonNode r = s.resetUserPassword(sel.username(), pw.isBlank() ? null : pw);
          Platform.runLater(() -> {
            if (r.path("ok").asBoolean(false)) {
              dlg.close();
              boolean generated = r.path("generated").asBoolean(false);
              String otp = r.path("oneTimePassword").asText("");
              setFeedback(adminFeedback, "Đã đặt lại mật khẩu cho " + sel.username()
                  + (generated ? " (mật khẩu 1 lần mới)." : " (mật khẩu tùy chọn)."), "#4ade80");
              if (generated && !otp.isBlank()) {
                showOneTimePasswordDialog("Đặt lại mật khẩu thành công", sel.username(), sel.role(), otp, false);
              }
              if (!isSelf) refreshAdminAll();
            } else {
              submitBtn.setDisable(false);
              errLabel.setText("[" + r.path("code").asText("ERROR") + "] " + r.path("message").asText());
              errLabel.setStyle("-fx-text-fill:#f87171;-fx-font-size:12;-fx-font-weight:bold;");
            }
          });
        } catch (Exception ex) {
          Platform.runLater(() -> {
            submitBtn.setDisable(false);
            errLabel.setText("Lỗi kết nối: " + ex.getMessage());
            errLabel.setStyle("-fx-text-fill:#f87171;-fx-font-size:12;-fx-font-weight:bold;");
          });
        }
      });
    });
    dlg.show();
  }

  private void doToggleUser() {
    OperatorSession s = session;
    UserRow sel = usersTable.getSelectionModel().getSelectedItem();
    if (s == null) return;
    if (sel == null) {
      setFeedback(adminFeedback, "Hãy chọn một tài khoản trong bảng Người dùng trước.", "#fbbf24");
      return;
    }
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

  private void openEnrollDeviceDialog() {
    OperatorSession s = session;
    if (s == null || !s.isAdmin()) return;

    TextField codeField = styledField("DEV-A-F05-A-15", 280);
    codeField.setPromptText("3–48 ký tự [A-Za-z0-9._-]");
    ComboBox<String> floorSelector = new ComboBox<>(FXCollections.observableArrayList(
        "1", "2", "3", "4", "5", "6", "7", "8", "9", "10"));
    floorSelector.setValue("5");
    floorSelector.setMaxWidth(Double.MAX_VALUE);
    ComboBox<String> zoneSelector = new ComboBox<>(FXCollections.observableArrayList("A", "B", "C", "D"));
    zoneSelector.setValue("A");
    zoneSelector.setMaxWidth(Double.MAX_VALUE);
    PasswordField secretField = new PasswordField();
    secretField.setPromptText("Tùy chọn (≥ 8 ký tự) — để trống để tự sinh 1 lần");
    secretField.setPrefWidth(280);

    Label errLabel = dialogNote("", "#f87171");
    Button submitBtn = accentBtn("Đăng ký thiết bị", "#16a34a");
    Button cancelBtn = accentBtn("Hủy", "#475569");

    GridPane form = new GridPane();
    form.setHgap(10);
    form.setVgap(10);
    form.add(fixedLabel("Mã thiết bị:"), 0, 0); form.add(codeField, 1, 0);
    form.add(fixedLabel("Tầng:"), 0, 1); form.add(floorSelector, 1, 1);
    form.add(fixedLabel("Zone:"), 0, 2); form.add(zoneSelector, 1, 2);
    form.add(fixedLabel("Secret tùy chọn:"), 0, 3); form.add(secretField, 1, 3);

    HBox buttons = new HBox(8, submitBtn, cancelBtn);
    buttons.setAlignment(Pos.CENTER_RIGHT);

    VBox body = new VBox(12,
        dialogHeading("Đăng ký thiết bị mới (ADMIN_DEVICE_ENROLL)"),
        dialogNote("Hỗ trợ secret tùy chọn (8–128 ký tự) hoặc tự sinh 24 ký tự an toàn (Argon2id) kèm Web Client Magic Link.", TEXT_MUTED),
        form, errLabel, buttons);
    body.setPrefWidth(480);

    Stage dlg = createModalDialog("Đăng ký thiết bị mới", body);
    dlg.setOnHidden(ev -> secretField.clear());
    cancelBtn.setOnAction(e -> dlg.close());
    submitBtn.setOnAction(e -> {
      String code = codeField.getText().trim();
      Integer floor = Integer.valueOf(floorSelector.getValue());
      String zone = zoneSelector.getValue();
      String customSecret = secretField.getText();
      Optional<String> validation = validateDeviceEnrollInput(code, floor, zone, customSecret);
      if (validation.isPresent()) {
        errLabel.setText(validation.get());
        errLabel.setStyle("-fx-text-fill:#f87171;-fx-font-size:12;-fx-font-weight:bold;");
        return;
      }
      submitBtn.setDisable(true);
      errLabel.setText("Đang đăng ký thiết bị qua TLS...");
      errLabel.setStyle("-fx-text-fill:#93c5fd;-fx-font-size:12;");
      bg.execute(() -> {
        try {
          JsonNode r = s.enrollDevice(code, floor, zone, customSecret.isBlank() ? null : customSecret);
          Platform.runLater(() -> {
            if (r.path("ok").asBoolean(false)) {
              dlg.close();
              boolean generated = r.path("generated").asBoolean(false);
              String oneTimeSecret = r.path("oneTimeSecret").asText("");
              String effectiveSecret = resolveEffectiveSecret(r, customSecret);
              String magicLink = OperatorSession.buildWebClientMagicLink(
                  System.getenv("AEGIS_BRIDGE_SCHEME"),
                  s.host(), OperatorSession.DEFAULT_WEB_BRIDGE_PORT, code, effectiveSecret);
              setFeedback(adminFeedback, "Đã đăng ký thiết bị " + code + " với Argon2id secret.", "#4ade80");
              showDeviceCredentialDialog("Cấp phát thiết bị thành công", code, generated, oneTimeSecret, magicLink);
              refreshAdminAll();
            } else {
              submitBtn.setDisable(false);
              errLabel.setText("[" + r.path("code").asText("ERROR") + "] " + r.path("message").asText());
              errLabel.setStyle("-fx-text-fill:#f87171;-fx-font-size:12;-fx-font-weight:bold;");
            }
          });
        } catch (Exception ex) {
          Platform.runLater(() -> {
            submitBtn.setDisable(false);
            errLabel.setText("Lỗi kết nối: " + ex.getMessage());
            errLabel.setStyle("-fx-text-fill:#f87171;-fx-font-size:12;-fx-font-weight:bold;");
          });
        }
      });
    });
    dlg.show();
  }

  private void openRotateDeviceSecretDialog() {
    OperatorSession s = session;
    if (s == null || !s.isAdmin()) return;
    DeviceRow sel = devicesTable.getSelectionModel().getSelectedItem();
    if (sel == null) {
      setFeedback(adminFeedback, "Hãy chọn một thiết bị trong bảng Thiết bị trước khi xoay secret.", "#fbbf24");
      return;
    }

    PasswordField secretField = new PasswordField();
    secretField.setPromptText("Secret mới (≥ 8 ký tự) — để trống để tự sinh 1 lần");
    secretField.setPrefWidth(290);

    Label errLabel = dialogNote("", "#f87171");
    Button submitBtn = accentBtn("Xoay secret ngay", "#7c3aed");
    Button cancelBtn = accentBtn("Hủy", "#475569");

    GridPane form = new GridPane();
    form.setHgap(10);
    form.setVgap(10);
    Label targetVal = new Label(sel.deviceCode() + " (Tầng " + sel.floor() + " · " + sel.zone() + ")");
    targetVal.setMnemonicParsing(false);
    targetVal.setStyle("-fx-text-fill:" + TEXT_MAIN + ";-fx-font-weight:bold;");
    form.add(fixedLabel("Thiết bị:"), 0, 0); form.add(targetVal, 1, 0);
    form.add(fixedLabel("Secret mới:"), 0, 1); form.add(secretField, 1, 1);

    HBox buttons = new HBox(8, submitBtn, cancelBtn);
    buttons.setAlignment(Pos.CENTER_RIGHT);

    VBox body = new VBox(12,
        dialogHeading("Xoay secret thiết bị (ADMIN_DEVICE_ROTATE_SECRET)"),
        dialogNote("Thiết bị đang kết nối sẽ bị ngắt kết nối tức thì và cần secret / Magic Link mới để đăng nhập lại.", "#fbbf24"),
        form, errLabel, buttons);
    body.setPrefWidth(480);

    Stage dlg = createModalDialog("Xoay secret thiết bị", body);
    dlg.setOnHidden(ev -> secretField.clear());
    cancelBtn.setOnAction(e -> dlg.close());
    submitBtn.setOnAction(e -> {
      String customSecret = secretField.getText();
      Optional<String> validation = validateOptionalSecret(customSecret, "Secret mới");
      if (validation.isPresent()) {
        errLabel.setText(validation.get());
        errLabel.setStyle("-fx-text-fill:#f87171;-fx-font-size:12;-fx-font-weight:bold;");
        return;
      }
      submitBtn.setDisable(true);
      errLabel.setText("Đang xoay secret thiết bị qua TLS...");
      errLabel.setStyle("-fx-text-fill:#93c5fd;-fx-font-size:12;");
      bg.execute(() -> {
        try {
          JsonNode r = s.rotateDeviceSecret(sel.deviceCode(), customSecret.isBlank() ? null : customSecret);
          Platform.runLater(() -> {
            if (r.path("ok").asBoolean(false)) {
              dlg.close();
              boolean generated = r.path("generated").asBoolean(false);
              String oneTimeSecret = r.path("oneTimeSecret").asText("");
              String effectiveSecret = resolveEffectiveSecret(r, customSecret);
              String magicLink = OperatorSession.buildWebClientMagicLink(
                  System.getenv("AEGIS_BRIDGE_SCHEME"),
                  s.host(), OperatorSession.DEFAULT_WEB_BRIDGE_PORT, sel.deviceCode(), effectiveSecret);
              setFeedback(adminFeedback, "Đã xoay secret cho thiết bị " + sel.deviceCode()
                  + " (phiên cũ đã bị ngắt).", "#4ade80");
              showDeviceCredentialDialog("Xoay secret thành công", sel.deviceCode(), generated, oneTimeSecret, magicLink);
              refreshAdminAll();
            } else {
              submitBtn.setDisable(false);
              errLabel.setText("[" + r.path("code").asText("ERROR") + "] " + r.path("message").asText());
              errLabel.setStyle("-fx-text-fill:#f87171;-fx-font-size:12;-fx-font-weight:bold;");
            }
          });
        } catch (Exception ex) {
          Platform.runLater(() -> {
            submitBtn.setDisable(false);
            errLabel.setText("Lỗi kết nối: " + ex.getMessage());
            errLabel.setStyle("-fx-text-fill:#f87171;-fx-font-size:12;-fx-font-weight:bold;");
          });
        }
      });
    });
    dlg.show();
  }

  private void doToggleDevice() {
    OperatorSession s = session;
    DeviceRow sel = devicesTable.getSelectionModel().getSelectedItem();
    if (s == null) return;
    if (sel == null) {
      setFeedback(adminFeedback, "Hãy chọn một thiết bị trong bảng Thiết bị trước.", "#fbbf24");
      return;
    }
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

  private void showOneTimePasswordDialog(String title, String username, String role,
                                         String oneTimePassword, boolean grantCreated) {
    TextField pwField = new TextField(oneTimePassword);
    pwField.setEditable(false);
    pwField.setStyle("-fx-font-family:monospace;-fx-font-size:13;-fx-font-weight:bold;");
    HBox.setHgrow(pwField, Priority.ALWAYS);

    Label copiedLbl = dialogNote("", "#4ade80");
    Button copyPwBtn = accentBtn("Sao chép mật khẩu", "#2563eb");
    copyPwBtn.setOnAction(e -> {
      copyToClipboard(oneTimePassword);
      copiedLbl.setText("✓ Đã sao chép mật khẩu 1 lần vào clipboard.");
    });

    TextArea summary = new TextArea(
        "Username        : " + username + "\n"
            + "Role            : " + (role == null ? "" : role) + "\n"
            + "One-Time Pass   : " + oneTimePassword
            + (grantCreated ? "\nPUBLISH Grant   : Đã cấp tự động (auto-grant)" : ""));
    summary.setEditable(false);
    summary.setPrefRowCount(4);
    summary.setStyle("-fx-font-family:monospace;");

    Button closeBtn = accentBtn("Đóng", "#475569");
    HBox pwRow = new HBox(8, pwField, copyPwBtn);
    pwRow.setAlignment(Pos.CENTER_LEFT);
    Region spacer = new Region();
    HBox.setHgrow(spacer, Priority.ALWAYS);
    HBox footer = new HBox(8, copiedLbl, spacer, closeBtn);
    footer.setAlignment(Pos.CENTER_LEFT);

    VBox body = new VBox(10,
        dialogHeading(title + " — " + username),
        dialogNote("⚠ Mật khẩu 1 lần này chỉ hiển thị DUY NHẤT LẦN NÀY (máy chủ chỉ lưu băm Argon2id).", "#fbbf24"),
        fixedLabel("Mật khẩu 1 lần:"),
        pwRow,
        summary,
        footer);
    body.setPrefWidth(520);

    Stage dlg = createModalDialog(title, body);
    dlg.setOnHidden(ev -> {
      pwField.clear();
      summary.clear();
    });
    closeBtn.setOnAction(e -> dlg.close());
    dlg.show();
  }

  private void showDeviceCredentialDialog(String title, String deviceCode, boolean generated,
                                          String oneTimeSecret, String magicLink) {
    Label copiedLbl = dialogNote("", "#4ade80");
    VBox body = new VBox(10);
    body.setPrefWidth(580);
    body.getChildren().add(dialogHeading(title + " — " + deviceCode));

    TextField secField = null;
    if (generated && oneTimeSecret != null && !oneTimeSecret.isBlank()) {
      body.getChildren().add(dialogNote(
          "⚠ Secret 1 lần này chỉ hiển thị DUY NHẤT LẦN NÀY (máy chủ chỉ lưu băm Argon2id).", "#fbbf24"));
      secField = new TextField(oneTimeSecret);
      secField.setEditable(false);
      secField.setStyle("-fx-font-family:monospace;-fx-font-size:13;-fx-font-weight:bold;");
      HBox.setHgrow(secField, Priority.ALWAYS);
      Button copySecBtn = accentBtn("Sao chép Secret", "#2563eb");
      copySecBtn.setOnAction(e -> {
        copyToClipboard(oneTimeSecret);
        copiedLbl.setText("✓ Đã sao chép One-Time Secret vào clipboard.");
      });
      HBox secRow = new HBox(8, secField, copySecBtn);
      secRow.setAlignment(Pos.CENTER_LEFT);
      body.getChildren().addAll(fixedLabel("One-Time Secret:"), secRow);
    } else {
      body.getChildren().add(dialogNote(
          "Đã áp dụng secret tùy chọn do quản trị viên nhập (máy chủ không lưu plaintext).", TEXT_MUTED));
    }

    TextField linkField = new TextField(magicLink);
    linkField.setEditable(false);
    linkField.setStyle("-fx-font-family:monospace;-fx-font-size:12;");
    HBox.setHgrow(linkField, Priority.ALWAYS);
    Button copyLinkBtn = accentBtn("Sao chép Magic Link", "#16a34a");
    copyLinkBtn.setOnAction(e -> {
      copyToClipboard(magicLink);
      copiedLbl.setText("✓ Đã sao chép Web Client Magic Link vào clipboard.");
    });
    HBox linkRow = new HBox(8, linkField, copyLinkBtn);
    linkRow.setAlignment(Pos.CENTER_LEFT);

    String cliCmd = (generated && oneTimeSecret != null && !oneTimeSecret.isBlank())
        ? ("DEVICE_SECRET=" + oneTimeSecret + " ./run client " + deviceCode + " auto")
        : ("DEVICE_SECRET=<your-custom-secret> ./run client " + deviceCode + " auto");
    TextArea details = new TextArea(
        "Device Code : " + deviceCode + "\n"
            + "Magic Link  : " + magicLink + "\n\n"
            + "Lệnh chạy JavaFX Client:\n" + cliCmd);
    details.setEditable(false);
    details.setWrapText(true);
    details.setPrefRowCount(5);
    details.setStyle("-fx-font-family:monospace;");

    Button closeBtn = accentBtn("Đóng", "#475569");
    Region spacer = new Region();
    HBox.setHgrow(spacer, Priority.ALWAYS);
    HBox footer = new HBox(8, copiedLbl, spacer, closeBtn);
    footer.setAlignment(Pos.CENTER_LEFT);

    body.getChildren().addAll(
        fixedLabel("Web Client Magic Link (LAN / Mobile / Desktop):"),
        linkRow,
        details,
        footer);

    Stage dlg = createModalDialog(title, body);
    final TextField secFieldToClear = secField;
    dlg.setOnHidden(ev -> {
      if (secFieldToClear != null) secFieldToClear.clear();
      linkField.clear();
      details.clear();
    });
    closeBtn.setOnAction(e -> dlg.close());
    dlg.show();
  }

  private Stage createModalDialog(String title, VBox content) {
    Stage dlg = new Stage();
    if (primaryStage != null) dlg.initOwner(primaryStage);
    dlg.initModality(Modality.WINDOW_MODAL);
    dlg.setTitle(title);
    content.setPadding(new Insets(16));
    content.setStyle("-fx-background-color:" + BG_DARK + ";-fx-font-family:'SF Pro Text','Segoe UI',sans-serif;");
    dlg.setScene(new Scene(content));
    dlg.sizeToScene();
    return dlg;
  }

  private static Label dialogHeading(String text) {
    Label l = new Label(text);
    l.setMnemonicParsing(false);
    l.setWrapText(true);
    l.setStyle("-fx-text-fill:" + TEXT_MAIN + ";-fx-font-size:14;-fx-font-weight:bold;");
    return l;
  }

  private static Label dialogNote(String text, String color) {
    Label l = new Label(text);
    l.setMnemonicParsing(false);
    l.setWrapText(true);
    l.setStyle("-fx-text-fill:" + color + ";-fx-font-size:12;");
    return l;
  }

  /**
   * Headless-testable conditional clipboard wipe: clears only when the clipboard still holds
   * the exact secret we copied (never clobbers unrelated user clipboard content).
   */
  static boolean clearClipboardIfUnchanged(String expectedSecret,
                                           java.util.function.Supplier<String> readClipboard,
                                           Runnable clearClipboard) {
    if (expectedSecret == null || expectedSecret.isEmpty()) return false;
    String current = readClipboard.get();
    if (expectedSecret.equals(current)) {
      clearClipboard.run();
      return true;
    }
    return false;
  }

  private void copyToClipboard(String text) {
    String secret = text == null ? "" : text;
    ClipboardContent cc = new ClipboardContent();
    cc.putString(secret);
    Clipboard.getSystemClipboard().setContent(cc);
    if (clipboardClearTimer != null) clipboardClearTimer.stop();
    if (!secret.isEmpty()) {
      PauseTransition timer = new PauseTransition(Duration.millis(CLIPBOARD_AUTO_CLEAR_MS));
      timer.setOnFinished(ev -> clearClipboardIfUnchanged(
          secret,
          () -> Clipboard.getSystemClipboard().getString(),
          () -> Clipboard.getSystemClipboard().clear()));
      clipboardClearTimer = timer;
      timer.playFromStart();
    }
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

  private static Label auditSummaryBadge(String text, String bgColor) {
    Label l = new Label(text);
    l.setMnemonicParsing(false);
    l.setMinHeight(Region.USE_PREF_SIZE);
    l.setStyle("-fx-background-color:" + bgColor
        + ";-fx-text-fill:white;-fx-font-weight:bold;-fx-font-size:11;"
        + "-fx-padding:4 10;-fx-background-radius:12;");
    return l;
  }

  private static TableColumn<AuditRow, String> styledAuditCol(
      String name, double width, Function<AuditRow, String> textFn, Function<AuditRow, String> styleFn) {
    TableColumn<AuditRow, String> c = col(name, width, textFn);
    c.setCellFactory(column -> new TableCell<>() {
      @Override protected void updateItem(String item, boolean empty) {
        super.updateItem(item, empty);
        if (empty || item == null) {
          setText(null);
          setStyle("");
        } else {
          setText(item);
          applyCellStyle();
        }
      }

      @Override public void updateSelected(boolean selected) {
        super.updateSelected(selected);
        applyCellStyle();
      }

      private void applyCellStyle() {
        if (isEmpty() || getItem() == null) {
          setStyle("");
          return;
        }
        AuditRow row = getTableRow() == null ? null : getTableRow().getItem();
        setStyle(isSelected() ? "" : styleFn.apply(row));
      }
    });
    return c;
  }

  private static <T> TableColumn<T, String> col(String name, double width, java.util.function.Function<T, String> fn) {
    TableColumn<T, String> c = new TableColumn<>(name);
    c.setPrefWidth(width);
    c.setCellValueFactory(d -> new SimpleStringProperty(fn.apply(d.getValue())));
    return c;
  }

  private void shutdown() {
    if (clipboardClearTimer != null) clipboardClearTimer.stop();
    disconnectNow();
    bg.shutdownNow();
  }

  @Override public void stop() { shutdown(); }

  public static void main(String[] args) {
    launch(args);
  }
}
