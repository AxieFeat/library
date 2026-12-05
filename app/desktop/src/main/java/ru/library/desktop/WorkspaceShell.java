package ru.library.desktop;

import java.util.SplittableRandom;
import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.beans.binding.Bindings;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.css.PseudoClass;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.Stop;
import javafx.util.Duration;

/** Fixed application chrome; the document scrolls independently of navigation. */
final class WorkspaceShell extends StackPane {
  private static final PseudoClass COMPACT = PseudoClass.getPseudoClass("compact");
  private static final PseudoClass WARNING = PseudoClass.getPseudoClass("warning");
  private static final double GRID_CELL = 24;
  private static final long GRID_SEED = 0x6A43C021L;
  private final BorderPane sidebar = new BorderPane();
  private final VBox navigation = new VBox(1);
  private final Label brand = Desk.label("Библиотека", "brand");
  private final Label location = Desk.label("", "location");
  private final ProgressIndicator busy = new ProgressIndicator();
  private final HBox toast = new HBox(12);
  private final Label toastText = Desk.label("", "toast-label");
  private final Label toastTitle = Desk.label("", "toast-title");
  private final PauseTransition toastLifetime = new PauseTransition(Duration.seconds(7));
  private final Canvas chrome = new Canvas();
  private final Canvas decorativeGrid = new Canvas();
  private final SimpleDoubleProperty navigationWidth = new SimpleDoubleProperty(260);
  private final javafx.beans.binding.DoubleBinding expansion =
      navigationWidth.subtract(64).divide(196);
  private final javafx.beans.binding.DoubleBinding captionOpacity =
      Bindings.createDoubleBinding(
          () -> Math.max(0, Math.min(1, (expansion.get() - .15) / .65)), expansion);
  private final Timeline navigationAnimation = new Timeline();
  private final VBox content;
  private final ScrollPane scroll;
  private final Button toggle;
  private final Button refreshButton;
  private boolean manuallyCompact;
  private boolean compactLayout;
  private boolean home;

  WorkspaceShell(VBox content, ScrollPane scroll, Runnable refresh) {
    this.content = content;
    this.scroll = scroll;

    var mark = new StackPane(Desk.icon(Icons.BRAND));
    mark.getStyleClass().add("brand-mark");
    var identity = new HBox(11, mark, brand);
    identity.setAlignment(Pos.CENTER_LEFT);
    identity.getStyleClass().add("workspace-name");
    brand.setMinWidth(0);
    brand.opacityProperty().bind(captionOpacity);

    navigation.getStyleClass().add("navigation");
    navigation.setMinWidth(0);
    var navScroll = new ScrollPane(navigation);
    navScroll.getStyleClass().add("navigation-scroll");
    navScroll.setFitToWidth(true);
    navScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
    navScroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);

    toggle =
        toolbarButton(
            "Свернуть меню",
            "toggleNavigation",
            "M3 4 H17 V16 H3 Z M8 4 V16",
            () -> {
              manuallyCompact = !manuallyCompact;
              updateLayout(getWidth(), scroll.getViewportBounds().getWidth());
            });
    var panelOutline =
        Desk.icon("M5 4 H15 Q17 4 17 6 V14 Q17 16 15 16 H5 Q3 16 3 14 V6 Q3 4 5 4 Z");
    var panelDivider = Desk.icon("M7.5 5 V15");
    panelOutline.setManaged(false);
    panelDivider.setManaged(false);
    panelDivider
        .translateXProperty()
        .bind(navigationWidth.negate().add(260).divide(196).multiply(5));
    var toggleIcon = new Pane(panelOutline, panelDivider);
    toggleIcon.setMinSize(20, 20);
    toggleIcon.setPrefSize(20, 20);
    toggleIcon.setMaxSize(20, 20);
    toggle.setGraphic(toggleIcon);
    var bottom = new HBox(toggle);
    bottom.setAlignment(Pos.CENTER_LEFT);
    bottom.getStyleClass().add("sidebar-bottom");

    sidebar.getStyleClass().add("sidebar");
    sidebar.minWidthProperty().bind(navigationWidth);
    sidebar.prefWidthProperty().bind(navigationWidth);
    sidebar.maxWidthProperty().bind(navigationWidth);
    var clip = new javafx.scene.shape.Rectangle();
    clip.widthProperty().bind(sidebar.widthProperty());
    clip.heightProperty().bind(sidebar.heightProperty());
    sidebar.setClip(clip);
    sidebar.setTop(identity);
    sidebar.setCenter(navScroll);
    sidebar.setBottom(bottom);

    refreshButton =
        toolbarButton("Обновить данные", "retry", "M16 8 A6 6 0 1 0 15 14 M16 3 V9 H10", refresh);
    busy.setId("busy");
    busy.setMaxSize(16, 16);
    busy.setPrefSize(16, 16);
    busy.setAccessibleText("Загрузка данных");
    busy.setMouseTransparent(true);
    location.setMinWidth(0);
    setBusy(false);
    var top = new HBox(12, location, Desk.spacer(), busy, refreshButton);
    top.getStyleClass().add("header");
    top.setAlignment(Pos.CENTER_LEFT);

    var footer = new HBox(Desk.label("Библиотека", "footer-name"));
    footer.setAlignment(Pos.CENTER);
    footer.getStyleClass().add("workspace-footer");
    decorativeGrid.setId("decorativeGrid");
    decorativeGrid.setManaged(false);
    decorativeGrid.setMouseTransparent(true);
    var body = new StackPane(decorativeGrid, scroll);
    decorativeGrid.widthProperty().bind(body.widthProperty());
    decorativeGrid.heightProperty().bind(body.heightProperty());
    decorativeGrid.widthProperty().addListener((o, a, b) -> drawDecorativeGrid());
    decorativeGrid.heightProperty().addListener((o, a, b) -> drawDecorativeGrid());
    var workspace = new BorderPane(body, top, null, footer, null);
    var frame = new BorderPane(workspace, null, null, null, sidebar);
    frame.getStyleClass().add("workspace-frame");
    getStyleClass().add("dashboard");
    scroll.getStyleClass().add("page-scroll");
    scroll.setFitToWidth(true);
    scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
    content.getStyleClass().add("page");
    content.setFocusTraversable(true);

    toast.getStyleClass().add("connection-toast");
    toast.setId("connectionToast");
    toast.setMaxWidth(365);
    toast.setMaxHeight(USE_PREF_SIZE);
    toast.setAlignment(Pos.TOP_LEFT);
    toastText.setWrapText(true);
    toastText.setId("connectionMessage");
    var dismiss =
        toolbarButton(
            "Закрыть уведомление",
            "dismissToast",
            "M5 5 L15 15 M15 5 L5 15",
            () -> toast.setVisible(false));
    toast.getChildren().addAll(new VBox(4, toastTitle, toastText), Desk.spacer(), dismiss);
    toast.setVisible(false);
    toastLifetime.setOnFinished(event -> toast.setVisible(false));
    StackPane.setAlignment(toast, Pos.BOTTOM_RIGHT);
    StackPane.setMargin(toast, new Insets(18, 18, 52, 18));

    chrome.setManaged(false);
    chrome.setMouseTransparent(true);
    chrome.widthProperty().bind(widthProperty());
    chrome.heightProperty().bind(heightProperty());
    getChildren().addAll(frame, chrome, toast);
    chrome.widthProperty().addListener((o, a, b) -> drawChrome());
    chrome.heightProperty().addListener((o, a, b) -> drawChrome());
    sidebar.widthProperty().addListener((o, a, b) -> drawChrome());
    top.heightProperty().addListener((o, a, b) -> drawChrome());
    footer.heightProperty().addListener((o, a, b) -> drawChrome());
    widthProperty()
        .addListener(
            (o, a, b) -> updateLayout(b.doubleValue(), scroll.getViewportBounds().getWidth()));
    scroll
        .viewportBoundsProperty()
        .addListener((o, a, b) -> updateLayout(getWidth(), b.getWidth()));
    updateLayout(1280, 1000);
  }

  Button addLink(String title, String id, String path, Runnable action) {
    var link = Desk.button(title, id, action);
    var icon = Desk.icon(path);
    icon.setScaleX(.86);
    icon.setScaleY(.86);
    if (path.equals(Icons.HOME)) icon.setTranslateY(-1);
    var iconSlot = new StackPane(icon);
    iconSlot.setMinSize(20, 20);
    iconSlot.setPrefSize(20, 20);
    iconSlot.setMaxSize(20, 20);
    var caption = Desk.label(title, "nav-caption");
    caption.setMinWidth(0);
    caption.opacityProperty().bind(captionOpacity);
    var graphic = new HBox(10, iconSlot, caption);
    graphic.setAlignment(Pos.CENTER_LEFT);
    graphic.setMinWidth(20);
    link.setGraphic(graphic);
    link.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
    link.setMaxWidth(Double.MAX_VALUE);
    link.setMinWidth(0);
    link.setAccessibleText(title);
    link.setTooltip(new Tooltip(title));
    link.getStyleClass().add("nav-link");
    navigation.getChildren().add(link);
    return link;
  }

  void group(String title) {
    var label = Desk.label(title, "nav-group");
    label.setMinWidth(0);
    label.opacityProperty().bind(captionOpacity);
    var height = expansion.multiply(38).add(8);
    label.minHeightProperty().bind(height);
    label.prefHeightProperty().bind(height);
    label.maxHeightProperty().bind(height);
    navigation.getChildren().add(label);
  }

  void location(String value) {
    location.setText(value);
  }

  void home(boolean value) {
    home = value;
    refreshButton.setVisible(!value);
    refreshButton.setManaged(!value);
    content.pseudoClassStateChanged(PseudoClass.getPseudoClass("home"), home);
    updateLayout(getWidth(), scroll.getViewportBounds().getWidth());
  }

  void setBusy(boolean loading) {
    busy.setVisible(loading);
    busy.setManaged(loading);
  }

  void showConnection(String title, String detail, boolean warning) {
    toastTitle.setText(title);
    toastText.setText(detail);
    toast.pseudoClassStateChanged(WARNING, warning);
    toast.setVisible(true);
    var reveal = new FadeTransition(Duration.millis(160), toast);
    reveal.setFromValue(0);
    reveal.setToValue(1);
    reveal.play();
    toastLifetime.playFromStart();
  }

  private void updateLayout(double width, double viewport) {
    boolean automatic = width > 0 && width < 890;
    boolean compact = automatic || manuallyCompact;
    if (compact != compactLayout) {
      compactLayout = compact;
      navigationAnimation.stop();
      navigationAnimation
          .getKeyFrames()
          .setAll(
              new KeyFrame(Duration.ZERO, new KeyValue(navigationWidth, navigationWidth.get())),
              new KeyFrame(
                  Duration.millis(300),
                  new KeyValue(navigationWidth, compact ? 64 : 260, Interpolator.EASE_BOTH)));
      navigationAnimation.play();
      navigationAnimation.setOnFinished(
          e -> {
            sidebar.pseudoClassStateChanged(COMPACT, compactLayout);
            drawChrome();
          });
    }
    toggle.setDisable(automatic);
    toggle.setAccessibleText(compact ? "Развернуть меню" : "Свернуть меню");
    double margin = Math.max(24, (viewport - (home ? 1000 : 1200)) / 2);
    content.setPadding(new Insets(home ? 54 : 31, margin, 48, margin));
    drawChrome();
  }

  private void drawChrome() {
    var g = chrome.getGraphicsContext2D();
    double width = chrome.getWidth(), height = chrome.getHeight();
    g.clearRect(0, 0, width, height);
    if (width <= 0 || height <= 0) return;
    g.setLineWidth(1);
    g.setStroke(Color.web("#dedfe2"));
    double divider = Math.floor(sidebar.getWidth()) + .5;
    double top = 57.5, bottom = Math.floor(height - 46) + .5;
    g.strokeLine(divider, 0, divider, height);
    g.strokeLine(0, top, width, top);
    g.strokeLine(0, bottom, width, bottom);
  }

  private void drawDecorativeGrid() {
    double width = decorativeGrid.getWidth();
    double height = decorativeGrid.getHeight();
    var g = decorativeGrid.getGraphicsContext2D();
    g.clearRect(0, 0, width, height);
    if (width <= 0 || height <= 0) return;
    g.setLineWidth(1);

    double right = Math.floor(width) - 16.5;
    double bottom = Math.floor(height) - .5;
    double spanX = Math.clamp(width * .53, 660, 1240);
    double spanY = Math.clamp(height * .34, 300, 450);
    drawGridDirection(g, true, right, bottom, spanY, spanX, GRID_SEED);
    drawGridDirection(g, false, right, bottom, spanX, spanY, ~GRID_SEED);
  }

  private static void drawGridDirection(
      GraphicsContext g,
      boolean horizontal,
      double right,
      double bottom,
      double spread,
      double reach,
      long seed) {
    // Each line has its own stable random pattern so resizing never reshuffles the decoration.
    for (int index = 0; ; index++) {
      double offset = 12 + index * GRID_CELL;
      double distance = offset / spread;
      if (distance > 1.4 || offset > (horizontal ? bottom : right)) break;
      var random = new SplittableRandom(seed + index * 0x9E3779B97F4A7C15L);
      double density = .91 * Math.clamp((1.4 - distance) / .64, 0, 1);
      if (random.nextDouble() > density) continue;

      double profile = Math.sqrt(Math.max(.025, 1 - distance * distance));
      double length = reach * profile * random.nextDouble(.68, 1.12);
      if (random.nextDouble() < .18) length += reach * random.nextDouble(.12, .38);
      if (length < GRID_CELL) continue;

      double x = horizontal ? right : right - offset;
      double y = horizontal ? bottom - offset : bottom;
      drawGridLine(g, horizontal, x, y, length, random);
    }
    g.setGlobalAlpha(1);
  }

  private static void drawGridLine(
      GraphicsContext g,
      boolean horizontal,
      double x,
      double y,
      double length,
      SplittableRandom random) {
    double outerX = horizontal ? x - length : x;
    double outerY = horizontal ? y : y - length;
    var color = Color.web("#dbe0e6", random.nextDouble(.46, .78));
    double fade = Math.min(.60, random.nextDouble(70, 180) / length);
    g.setStroke(
        new LinearGradient(
            outerX,
            outerY,
            x,
            y,
            false,
            CycleMethod.NO_CYCLE,
            new Stop(0, Color.TRANSPARENT),
            new Stop(fade, color),
            new Stop(1, color)));

    // Leave occasional gaps inside the dense grid, aligned to the original cell spacing.
    int cells = (int) (length / GRID_CELL);
    if (cells >= 6 && random.nextDouble() < .55) {
      double gapStart = random.nextInt(2, cells - 2) * GRID_CELL;
      double gapEnd = Math.min(length, gapStart + random.nextInt(1, 4) * GRID_CELL);
      strokeGridSegment(g, horizontal, x, y, 0, gapStart);
      strokeGridSegment(g, horizontal, x, y, gapEnd, length);
    } else {
      strokeGridSegment(g, horizontal, x, y, 0, length);
    }
  }

  private static void strokeGridSegment(
      GraphicsContext g, boolean horizontal, double x, double y, double from, double to) {
    if (to <= from) return;
    if (horizontal) g.strokeLine(x - from, y, x - to, y);
    else g.strokeLine(x, y - from, x, y - to);
  }

  static Button toolbarButton(String title, String id, String path, Runnable action) {
    var button = Desk.button("", id, action);
    button.setGraphic(Desk.icon(path));
    button.setAccessibleText(title);
    button.setTooltip(new Tooltip(title));
    button.getStyleClass().add("icon-button");
    return button;
  }
}
