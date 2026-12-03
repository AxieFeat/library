package ru.library.desktop;

import java.util.ArrayList;
import java.util.List;
import javafx.animation.PauseTransition;
import javafx.css.PseudoClass;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

final class WorkspaceShell extends StackPane {
  private static final PseudoClass COMPACT = PseudoClass.getPseudoClass("compact");
  private static final PseudoClass WARNING = PseudoClass.getPseudoClass("warning");
  private final VBox sidebar = new VBox(4);
  private final List<Button> sidebarButtons = new ArrayList<>();
  private final Label brand = Desk.label("Библиотека", "brand");
  private final Label location = Desk.label("", "location");
  private final ProgressIndicator busy = new ProgressIndicator();
  private final HBox toast = new HBox(12);
  private final Label toastText = Desk.label("", "toast-label");
  private final Label toastTitle = Desk.label("", "toast-title");
  private final PauseTransition toastLifetime = new PauseTransition(Duration.seconds(7));
  private final VBox content;
  private final ScrollPane scroll;
  private final Button toggle;
  private boolean manuallyCompact;

  WorkspaceShell(VBox content, ScrollPane scroll, Runnable refresh, Runnable search) {
    this.content = content;
    this.scroll = scroll;
    var mark =
        new StackPane(
            Desk.icon("M2 4 Q6 3 10 6 Q14 3 18 4 V15 Q14 14 10 17 Q6 14 2 15 Z M10 6 V17"));
    mark.getStyleClass().add("brand-mark");
    mark.setMinSize(32, 32);
    mark.setMaxSize(32, 32);
    var identity = new HBox(9, mark, brand);
    identity.setAlignment(Pos.CENTER_LEFT);
    identity.getStyleClass().add("workspace-name");
    sidebar.getStyleClass().add("sidebar");
    sidebar.getChildren().add(identity);
    addLink("Найти книгу", "quickFind", "M8 3 A5 5 0 1 0 8 13 A5 5 0 1 0 8 3 M12 12 L17 17", search)
        .getStyleClass()
        .add("quick-find");

    toggle =
        toolbarButton(
            "Свернуть меню",
            "toggleNavigation",
            "M3 4 H17 V16 H3 Z M8 4 V16",
            () -> {
              manuallyCompact = !manuallyCompact;
              layout(getWidth(), scroll.getViewportBounds().getWidth());
            });
    var refreshButton =
        toolbarButton("Обновить данные", "retry", "M16 8 A6 6 0 1 0 15 14 M16 3 V9 H10", refresh);
    busy.setId("busy");
    busy.setMaxSize(16, 16);
    busy.setPrefSize(16, 16);
    busy.setAccessibleText("Загрузка данных");
    busy.setMouseTransparent(true);
    setBusy(false);
    var top = new HBox(13, toggle, location, Desk.spacer(), busy, refreshButton);
    top.getStyleClass().add("header");
    top.setAlignment(Pos.CENTER_LEFT);
    var workspace = new BorderPane(scroll, top, null, null, null);
    var frame = new BorderPane(workspace, null, null, null, sidebar);
    frame.getStyleClass().add("workspace-frame");
    getStyleClass().add("dashboard");
    scroll.getStyleClass().add("page-scroll");
    scroll.setFitToWidth(true);
    scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
    content.getStyleClass().add("page");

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
            "M5 5 L15 15 M5 15 L15 5",
            () -> toast.setVisible(false));
    toast.getChildren().addAll(new VBox(4, toastTitle, toastText), Desk.spacer(), dismiss);
    toast.setVisible(false);
    toastLifetime.setOnFinished(event -> toast.setVisible(false));
    StackPane.setAlignment(toast, Pos.BOTTOM_RIGHT);
    StackPane.setMargin(toast, new Insets(18));
    getChildren().addAll(frame, toast);
    widthProperty()
        .addListener((o, a, b) -> layout(b.doubleValue(), scroll.getViewportBounds().getWidth()));
    scroll.viewportBoundsProperty().addListener((o, a, b) -> layout(getWidth(), b.getWidth()));
  }

  Button addLink(String title, String id, String path, Runnable action) {
    var item = Desk.button(title, id, action);
    item.setGraphic(Desk.icon(path));
    item.setMaxWidth(Double.MAX_VALUE);
    item.setAccessibleText(title);
    item.setTooltip(new Tooltip(title));
    item.getStyleClass().add("nav-link");
    sidebarButtons.add(item);
    sidebar.getChildren().add(item);
    return item;
  }

  void group(String title) {
    var label = Desk.label(title, "nav-group");
    label.managedProperty().bind(label.visibleProperty());
    sidebar.getChildren().add(label);
  }

  void location(String value) {
    location.setText(value);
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
    toastLifetime.playFromStart();
  }

  private void layout(double width, double viewport) {
    boolean automatic = width > 0 && width < 890;
    boolean compact = automatic || manuallyCompact;
    sidebar.pseudoClassStateChanged(COMPACT, compact);
    sidebar.setPrefWidth(compact ? 64 : 218);
    brand.setVisible(!compact);
    brand.setManaged(!compact);
    sidebar.getChildren().stream()
        .filter(n -> n.getStyleClass().contains("nav-group"))
        .forEach(n -> n.setVisible(!compact));
    sidebarButtons.forEach(
        b -> b.setContentDisplay(compact ? ContentDisplay.GRAPHIC_ONLY : ContentDisplay.LEFT));
    toggle.setDisable(automatic);
    toggle.setAccessibleText(compact ? "Развернуть меню" : "Свернуть меню");
    double margin = Math.max(20, (viewport - 1080) / 2);
    content.setPadding(new Insets(25, margin, 30, margin));
  }

  private static Button toolbarButton(String title, String id, String path, Runnable action) {
    var button = Desk.button("", id, action);
    button.setGraphic(Desk.icon(path));
    button.setAccessibleText(title);
    button.setTooltip(new Tooltip(title));
    button.getStyleClass().add("icon-button");
    return button;
  }
}
