package ru.library.desktop;

import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.image.PixelFormat;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.PickResult;
import javafx.stage.*;
import javax.imageio.ImageIO;

public class DesktopScenario {
  public static void main(String[] args) throws Exception {
    boolean offline = java.util.Arrays.asList(args).contains("--offline");
    var demo = offline ? OfflineLibraryData.fixture() : ServiceScenario.seed();
    var app = offline ? OfflineDesk.class : Desk.class;
    var launched = new Thread(() -> Application.launch(app), "javafx");
    launched.start();
    try {
      if (offline) {
        await(
            () -> stage() != null && stage().getScene().getRoot().lookup(".loading-chart") != null);
        capture("overview-loading.png");
        fx(
            () -> {
              var empty =
                  DashboardCharts.overview(
                      java.util.List.of(), new LibraryData.Totals(0, 0, 0), ignored -> {});
              if (empty.lookupAll(".chart-empty").size() != 5
                  || empty.lookup(".stock-total-value") == null)
                throw new AssertionError("Нет состояния пустых графиков");
              return null;
            });
      }
      await(
          () -> stage() != null && ready() && node("stockChart") != null && node("status") == null);
      await(() -> node("homeGreeting") != null && node("homeGreeting").getOpacity() > .99);
      if (offline && java.util.Arrays.asList(args).contains("--tables-only")) {
        for (double width : new double[] {1296, 1000, 710}) {
          verifyWindowResize("navCATALOG", "books", width);
          verifyWindowResize("navHISTORY", "loanHistory", width);
          verifyWindowResize("navREADERS", "readersTable", width);
        }
        verifyLargeHistoryResize();
        verifyManualResizeThenMaximize();
        fire("navHISTORY");
        await(() -> ready() && listSize("loanHistory") > 0);
        await(() -> !scrollbarVisible("loanHistory", javafx.geometry.Orientation.VERTICAL));
        verifyTableEdges("loanHistory", false);
        verifyIndependentResize("loanHistory");
        fire("navREADERS");
        await(() -> ready() && listSize("readersTable") == 50);
        await(() -> scrollbarVisible("readersTable", javafx.geometry.Orientation.VERTICAL));
        fx(
            () -> {
              ((TableView<?>) node("readersTable")).scrollTo(49);
              return null;
            });
        verifyTableEdges("readersTable", true);
        System.out.println("PASS: table layout and independent column resize");
        return;
      }
      fx(
          () -> {
            stage().getScene().getRoot().applyCss();
            if (javafx.scene.text.Font.getFamilies().contains("Segoe UI")) {
              verifyFont(
                  ((Label) node("homeGreeting")).getFont(), javafx.scene.text.FontWeight.SEMI_BOLD);
              verifyFont(button("navHOME").getFont(), javafx.scene.text.FontWeight.SEMI_BOLD);
              verifyFont(button("navCATALOG").getFont(), javafx.scene.text.FontWeight.NORMAL);
              verifyFont(
                  ((TextField) node("query")).getFont(), javafx.scene.text.FontWeight.NORMAL);
              verifyFont(
                  ((Label) node("stockChart").lookup(".ring-value")).getFont(),
                  javafx.scene.text.FontWeight.SEMI_BOLD);
            }
            return null;
          });
      var firstGreeting = fx(() -> ((Label) node("homeGreeting")).getText());
      double navY =
          fx(
              () ->
                  button("navCATALOG")
                      .localToScene(button("navCATALOG").getBoundsInLocal())
                      .getCenterY());
      fire("toggleNavigation");
      await(
          () ->
              button("navHOME").lookup(".nav-caption").getOpacity() == 0
                  && ((javafx.scene.layout.Region) stage().getScene().lookup(".sidebar")).getWidth()
                      <= 65
                  && button("navCATALOG")
                          .localToScene(button("navCATALOG").getBoundsInLocal())
                          .getCenterY()
                      < navY - 30);
      capture("sidebar-compact.png");
      fire("toggleNavigation");
      await(
          () ->
              button("navHOME").lookup(".nav-caption").getOpacity() == 1
                  && Math.abs(
                          button("navCATALOG")
                                  .localToScene(button("navCATALOG").getBoundsInLocal())
                                  .getCenterY()
                              - navY)
                      < 1);
      capture("desktop.png");
      if (offline) {
        fx(
            () -> {
              stage().setWidth(2400);
              stage().setHeight(1380);
              return null;
            });
        await(
            () -> stage().getScene().getWidth() >= 1600 && stage().getScene().getHeight() >= 1000);
        capture("desktop-wide.png");
        fx(
            () -> {
              stage().setWidth(1296);
              stage().setHeight(889);
              return null;
            });
        await(() -> stage().getScene().getWidth() < 1400);
      }
      fire("navCATALOG");
      if (offline) {
        await(
            () ->
                node("books") instanceof TableView<?> table
                    && table.getPlaceholder().getStyleClass().contains("loading-skeleton"));
        capture("catalog-loading.png");
      }
      await(() -> ready() && listSize("books") > 0);
      fx(
          () -> {
            stage().getScene().getRoot().applyCss();
            if (javafx.scene.text.Font.getFamilies().contains("Segoe UI")) {
              verifyFont(
                  ((Label) stage().getScene().lookup(".page-title")).getFont(),
                  javafx.scene.text.FontWeight.SEMI_BOLD);
              verifyFont(button("newBook").getFont(), javafx.scene.text.FontWeight.SEMI_BOLD);
            }
            return null;
          });
      capture("catalog.png");
      verifyTableHeaders("books");
      if (offline) {
        verifyColumnSettings("books");
        fx(
            () -> {
              var table = (TableView<?>) node("books");
              table.getSelectionModel().select(4);
              if (table.getSelectionModel().getSelectedItem() != null)
                throw new AssertionError("Разделитель каталога выбран");
              if (table.getColumns().stream().anyMatch(TableColumn::isReorderable))
                throw new AssertionError("Колонки перемещаемы");
              return null;
            });
        fx(
            () -> {
              var table = (TableView) node("books");
              var column = (TableColumn) table.getColumns().getFirst();
              column.setSortType(TableColumn.SortType.DESCENDING);
              table.getSortOrder().setAll(column);
              table.sort();
              var indicator = (javafx.scene.Group) column.getGraphic();
              var active = javafx.css.PseudoClass.getPseudoClass("active");
              if (!indicator.getChildren().get(1).getPseudoClassStates().contains(active)
                  || indicator.getChildren().get(0).getPseudoClassStates().contains(active))
                throw new AssertionError("Неверное направление стрелки сортировки");
              return null;
            });
        await(() -> listSize("books") == 17);
        fx(
            () -> {
              var table = (TableView) node("books");
              var availability = (TableColumn) table.getColumns().getLast();
              availability.setSortType(TableColumn.SortType.ASCENDING);
              table.getSortOrder().setAll(availability);
              var first = availability.getCellData(0).toString();
              if (!first.matches("\\d{2}\\.\\d{2}\\.\\d{4}"))
                throw new AssertionError(
                    "Expected return is not included in ascending stock order: " + first);
              var divider =
                  table.lookupAll(".table-row-cell.match-divider").stream()
                      .filter(n -> n.isVisible())
                      .findFirst()
                      .orElseThrow();
              if (!close(divider.getLayoutBounds().getHeight(), 28))
                throw new AssertionError("Catalog separator is not 28px tall");
              return null;
            });
        capture("catalog-sorted.png");
        fx(
            () -> {
              ((ToggleButton) node("archiveFilter")).fire();
              return null;
            });
        await(() -> ready() && listSize("books") == 0);
        fx(
            () -> {
              ((ToggleButton) node("archiveFilter")).fire();
              return null;
            });
        await(() -> ready() && listSize("books") > 0);
        search("Белые ночи 2022");
        await(
            () ->
                listSize("books") == 1
                    && node("searchResults") == null
                    && node("books").lookup(".match-highlight") != null);
        fx(
            () -> {
              var row =
                  node("books").lookupAll(".table-row-cell").stream()
                      .filter(n -> n instanceof TableRow<?> r && !r.isEmpty())
                      .findFirst()
                      .orElseThrow();
              clickRow(row, 1);
              if (node("copies") != null)
                throw new AssertionError("Single click opened catalog book");
              clickRow(row, 2);
              return null;
            });
        await(() -> ready() && node("copies") != null);
        fx(
            () -> {
              if (!((TableView<?>) node("copies")).getSelectionModel().isEmpty())
                throw new AssertionError("Book details automatically selected a copy");
              return null;
            });
        fire("closeBook");
        await(() -> ready() && node("books") != null);
      }
      fire("navHOME");
      await(() -> ready() && node("stockChart") != null);
      if (firstGreeting.equals(fx(() -> ((Label) node("homeGreeting")).getText())))
        throw new AssertionError("Приветствие не изменилось при возвращении на обзор");
      if (offline) {
        await(() -> ((TextField) node("query")).getText().isEmpty());
        fire("search");
        fx(
            () -> {
              if (node("searchResults") != null
                  || Window.getWindows().stream()
                      .filter(Window::isShowing)
                      .anyMatch(
                          w ->
                              w.getScene() != null
                                  && w.getScene().lookup(".search-popover") != null))
                throw new AssertionError("Пустой поиск открыл меню");
              return null;
            });
        fx(
            () -> {
              var input = (TextField) node("query");
              input.requestFocus();
              input.setText("нет в наличии");
              return null;
            });
        await(() -> ready() && listSize("searchResults") == 0);
        fx(
            () -> {
              var input = (TextField) node("query");
              Event.fireEvent(
                  input,
                  new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.A, false, true, false, false));
              if (!input.getSelectedText().equals(input.getText()))
                throw new AssertionError("Ctrl+A не работает при открытом поиске");
              Event.fireEvent(
                  input,
                  new KeyEvent(
                      KeyEvent.KEY_PRESSED, "", "", KeyCode.LEFT, false, false, false, false));
              if (input.getCaretPosition() != 0 || !input.getSelectedText().isEmpty())
                throw new AssertionError("Стрелка влево не работает при открытом поиске");
              input.clear();
              return null;
            });
        await(() -> node("searchResults") == null && node("query").isFocused());
        search("нал");
        await(() -> ready() && listSize("searchResults") == 0);
        search("тест прокрутки");
        await(() -> ready() && listSize("searchResults") == 12);
        await(
            () ->
                node("searchResults").lookup(".scroll-bar:vertical") instanceof ScrollBar bar
                    && bar.isVisible());
        await(() -> node("searchResults").lookup(".search-result-arrow") != null);
        await(() -> node("searchResults").lookup(".unavailable-first") != null);
        await(() -> Math.abs(searchEdgeGap(true) - 4) <= .6);
        fx(
            () -> {
              var list = (ListView<?>) node("searchResults");
              var flow = (javafx.scene.control.skin.VirtualFlow<?>) list.lookup(".virtual-flow");
              list.getSelectionModel().clearSelection();
              double position = flow.getPosition();
              var input = node("query");
              Event.fireEvent(
                  input,
                  new KeyEvent(
                      KeyEvent.KEY_PRESSED, "", "", KeyCode.DOWN, false, false, false, false));
              Event.fireEvent(
                  input,
                  new KeyEvent(
                      KeyEvent.KEY_PRESSED, "", "", KeyCode.DOWN, false, false, false, false));
              if (list.getSelectionModel().getSelectedIndex() != 1
                  || Math.abs(flow.getPosition() - position) > .001)
                throw new AssertionError("Клавиатурный выбор прокручивает уже видимые строки");
              return null;
            });
        fx(
            () -> {
              var list = (ListView<?>) node("searchResults");
              var firstUnavailable = (ListCell<?>) list.lookup(".unavailable-first");
              if (firstUnavailable.getIndex() != 0
                  || firstUnavailable.getStyleClass().contains("unavailable-last"))
                throw new AssertionError("Неверное начало группы недоступных книг");
              var footer =
                  (javafx.scene.layout.Region) list.getScene().lookup(".search-keyboard-footer");
              if (footer.getParent().getLayoutBounds().getWidth() - footer.getWidth() > 2.1)
                throw new AssertionError("Подсказка не занимает всю ширину окна");
              var cell =
                  list.lookupAll(".list-cell").stream()
                      .filter(
                          n ->
                              n instanceof ListCell<?> c
                                  && !c.isEmpty()
                                  && !c.isHover()
                                  && c.lookup(".search-result-arrow") != null)
                      .map(n -> (ListCell<?>) n)
                      .findFirst()
                      .orElseThrow();
              var arrow = cell.lookup(".search-result-arrow");
              list.getSelectionModel().clearSelection();
              if (arrow.isVisible()) throw new AssertionError("Стрелка видна без выбора");
              list.getSelectionModel().select(cell.getIndex());
              if (!arrow.isVisible())
                throw new AssertionError("Стрелка не видна у выбранной книги");
              var scrollbar = list.lookup(".scroll-bar:vertical");
              if (scrollbar.localToScene(scrollbar.getBoundsInLocal()).getMinX()
                      - arrow.localToScene(arrow.getBoundsInLocal()).getMaxX()
                  < 12) throw new AssertionError("Стрелка слишком близко к скроллбару");
              return null;
            });
        capturePopup("search-scroll.png", "searchResults");
        fx(
            () -> {
              var list = node("searchResults");
              Event.fireEvent(
                  list,
                  new javafx.scene.input.ScrollEvent(
                      javafx.scene.input.ScrollEvent.SCROLL,
                      20,
                      20,
                      20,
                      20,
                      false,
                      false,
                      false,
                      false,
                      false,
                      false,
                      0,
                      -180,
                      0,
                      -180,
                      javafx.scene.input.ScrollEvent.HorizontalTextScrollUnits.NONE,
                      0,
                      javafx.scene.input.ScrollEvent.VerticalTextScrollUnits.NONE,
                      0,
                      0,
                      new PickResult(list, 20, 20)));
              return null;
            });
        await(
            () ->
                node("searchResults").lookup(".virtual-flow")
                        instanceof javafx.scene.control.skin.VirtualFlow<?> flow
                    && flow.getPosition() > .1);
        fx(
            () -> {
              ((ListView<?>) node("searchResults")).scrollTo(11);
              return null;
            });
        await(
            () ->
                node("searchResults").lookup(".unavailable-last") instanceof ListCell<?> cell
                    && cell.getIndex() == 11
                    && !cell.getStyleClass().contains("unavailable-first"));
        await(() -> Math.abs(searchEdgeGap(false) - 4) <= .6);
      }
      search("Достоевский ночи");
      await(
          () ->
              ready()
                  && listSize("searchResults") == 2
                  && textExists(LibraryData.date(demo.nearestDue()))
                  && node("searchResults").lookup(".expected-return") != null);
      capture("search.png");
      if (offline) {
        await(
            () ->
                node("searchResults").lookup(".scroll-bar:vertical") instanceof ScrollBar bar
                    && !bar.isVisible());
        await(() -> Math.abs(searchEdgeGap(true) - searchEdgeGap(false)) <= .6);
        fx(
            () -> {
              var list = (ListView<?>) node("searchResults");
              Node expectedCell = list.lookup(".expected-return");
              while (!(expectedCell instanceof ListCell<?>))
                expectedCell = expectedCell.getParent();
              if (expectedCell.getStyleClass().contains("match-unavailable"))
                throw new AssertionError("Ожидаемая книга попала в недоступные");
              var expectedGraphic = ((ListCell<?>) expectedCell).getGraphic();
              list.getSelectionModel().selectFirst();
              Event.fireEvent(
                  list,
                  new KeyEvent(
                      KeyEvent.KEY_PRESSED, "", "", KeyCode.DOWN, false, false, false, false));
              if (list.getSelectionModel().getSelectedIndex() != 1)
                throw new AssertionError("Клавиатурная навигация к ожидаемой книге не работает");
              Event.fireEvent(
                  list,
                  new KeyEvent(
                      KeyEvent.KEY_PRESSED, "", "", KeyCode.UP, false, false, false, false));
              if (list.getSelectionModel().getSelectedIndex() != 0)
                throw new AssertionError("Не работает навигация вверх");
              if (((ListCell<?>) expectedCell).getGraphic() != expectedGraphic)
                throw new AssertionError("Search graphic recreated on keyboard selection");
              list.getSelectionModel().clearSelection();
              return null;
            });
      }
      capturePopup("search-popover.png", "searchResults");
      await(() -> node("searchResults").lookup(".match-highlight") != null);
      fx(
          () -> {
            var target = node("stockChart");
            Event.fireEvent(
                target,
                new MouseEvent(
                    MouseEvent.MOUSE_PRESSED,
                    5,
                    5,
                    5,
                    5,
                    MouseButton.PRIMARY,
                    1,
                    false,
                    false,
                    false,
                    false,
                    true,
                    false,
                    false,
                    false,
                    false,
                    true,
                    new PickResult(target, 5, 5)));
            return null;
          });
      await(() -> node("searchResults") == null);
      search("Достоевский ночи");
      await(() -> ready() && listSize("searchResults") == 2);
      fx(
          () -> {
            Event.fireEvent(
                node("searchResults"),
                new KeyEvent(
                    KeyEvent.KEY_PRESSED, "", "", KeyCode.ESCAPE, false, false, false, false));
            return null;
          });
      await(() -> node("searchResults") == null);
      search("Достоевский ночи 2022");
      await(
          () ->
              ready()
                  && listSize("searchResults") == 1
                  && textExists(LibraryData.date(demo.nearestDue())));
      if (offline) await(() -> Math.abs(searchEdgeGap(true) - searchEdgeGap(false)) <= .6);
      search("Достоевский ночи");
      await(() -> ready() && listSize("searchResults") == 2);
      await(
          () ->
              node("searchResults") != null
                  && node("searchResults").lookup(".expected-return") != null);
      fx(
          () -> {
            var matches = node("searchResults");
            var cell = matches.lookup(".expected-return");
            while (!(cell instanceof ListCell<?>)) cell = cell.getParent();
            Event.fireEvent(
                cell,
                new MouseEvent(
                    MouseEvent.MOUSE_CLICKED,
                    1,
                    1,
                    1,
                    1,
                    MouseButton.PRIMARY,
                    1,
                    false,
                    false,
                    false,
                    false,
                    false,
                    false,
                    false,
                    false,
                    false,
                    true,
                    new PickResult(cell, 1, 1)));
            return null;
          });
      await(() -> ready() && listSize("copies") == 2 && enabled("receive"));
      fire("closeBook");
      await(
          () ->
              ready()
                  && node("searchResults") == null
                  && node("recentBook" + demo.unavailableBook()) != null);
      fire("recentBook" + demo.unavailableBook());
      await(() -> ready() && listSize("copies") == 2);
      fire("closeBook");
      await(() -> ready() && enabled("clearQuery"));
      fire("clearQuery");
      await(() -> ready() && node("query") instanceof TextField field && field.getText().isEmpty());
      await(() -> textExists("Недавние поиски") && !textExists("Аргументы поиска"));
      await(
          () ->
              Window.getWindows().stream()
                  .filter(Window::isShowing)
                  .filter(w -> w.getScene() != null)
                  .map(w -> w.getScene().lookup(".search-popover"))
                  .filter(java.util.Objects::nonNull)
                  .anyMatch(n -> n.getOpacity() > .99));
      capturePopup("search-recent.png", null);
      if (offline) {
        fx(
            () -> {
              var field = (TextField) node("query");
              Event.fireEvent(
                  field,
                  new KeyEvent(
                      KeyEvent.KEY_PRESSED, "", "", KeyCode.DOWN, false, false, false, false));
              Event.fireEvent(
                  field,
                  new KeyEvent(
                      KeyEvent.KEY_PRESSED, "", "", KeyCode.DOWN, false, false, false, false));
              var recent =
                  Window.getWindows().stream()
                      .filter(Window::isShowing)
                      .filter(w -> w.getScene() != null)
                      .flatMap(w -> w.getScene().getRoot().lookupAll(".recent-query").stream())
                      .filter(
                          n ->
                              n.getPseudoClassStates()
                                  .contains(
                                      javafx.css.PseudoClass.getPseudoClass("keyboard-selected")))
                      .findFirst()
                      .orElseThrow();
              String expected = ((Button) recent).getText().substring(3);
              Event.fireEvent(
                  field,
                  new KeyEvent(
                      KeyEvent.KEY_PRESSED, "", "", KeyCode.ENTER, false, false, false, false));
              if (!field.getText().equals(expected))
                throw new AssertionError(
                    "Enter не выбирает недавний запрос: expected="
                        + expected
                        + ", actual="
                        + field.getText());
              return null;
            });
      }
      search("Белые ночи 2018");
      await(() -> ready() && listSize("searchResults") == 1 && textExists("В наличии  3 из 3"));
      fx(
          () -> {
            var matches = (ListView<?>) node("searchResults");
            matches.getSelectionModel().selectFirst();
            Event.fireEvent(
                matches,
                new KeyEvent(
                    KeyEvent.KEY_PRESSED, "", "", KeyCode.ENTER, false, false, false, false));
            return null;
          });
      await(() -> ready() && listSize("copies") == 3 && enabled("issue"));
      capture("book.png");
      verifyTableHeaders("copies");
      fx(
          () -> {
            ((TableView<?>) node("copies")).getSelectionModel().select(1);
            return null;
          });
      openDialog("issue");
      captureDialog("issue-form.png");
      fx(
          () -> {
            ((Button) dialog().lookup("#quickRegisterReader")).fire();
            return null;
          },
          false);
      await(() -> registrationDialog() != null);
      if (offline) {
        await(() -> registrationDialog().getOpacity() > .99);
        fx(
            () -> {
              var parent = (DialogPane) dialog().lookup("#dialogCard");
              var child = (DialogPane) registrationDialog().lookup("#dialogCard");
              if (child.getWidth() <= parent.getWidth() || child.getHeight() <= parent.getHeight())
                throw new AssertionError("Окно регистрации не перекрывает выдачу");
              var window = registrationDialog();
              verifyOverlayBounds(stage(), window);
              clickBackdrop(window);
              if (window.getParent() == null) throw new AssertionError("Нет анимации закрытия");
              return null;
            });
        await(() -> registrationDialog() == null && dialog() != null);
        fx(
            () -> {
              ((Button) dialog().lookup("#quickRegisterReader")).fire();
              return null;
            },
            false);
        await(() -> registrationDialog() != null);
      }
      fx(
          () -> {
            var scene = registrationDialog();
            var code =
                String.format(
                    "%010d",
                    java.util.concurrent.ThreadLocalRandom.current().nextLong(10_000_000_000L));
            var fields =
                java.util.Map.of(
                    "fullName",
                    "Тестовый Читатель Демонстрация",
                    "birthDate",
                    "01.01.1990",
                    "passportSeries",
                    code.substring(0, 4),
                    "passportNumber",
                    code.substring(4),
                    "phone",
                    "+70000000000");
            fields.forEach((key, value) -> ((TextField) scene.lookup("#" + key)).setText(value));
            if (!((TextField) scene.lookup("#phone")).getText().equals("+7 (000) 000-00-00"))
              throw new AssertionError("Маска телефона");
            ((Button) scene.lookup("#confirmReader")).fire();
            return null;
          });
      await(() -> dialog() != null && !((Button) dialog().lookup("#confirm")).isDisabled());
      fx(
          () -> {
            ((Button) dialog().lookup("#confirm")).fire();
            return null;
          });
      await(() -> ready() && enabled("receive") && textExists("Доступно 2 из 3"));
      capture("issued.png");
      openDialog("receive");
      confirmDialog();
      await(() -> ready() && enabled("issue") && textExists("Доступно 3 из 3"));
      capture("returned.png");
      if (offline) {
        openDialog("issue");
        fx(
            () -> {
              ((TextField) dialog().lookup("#readerQuery"))
                  .setText("Тестовый Читатель Демонстрация");
              return null;
            });
        await(
            () ->
                dialog() != null
                    && ((ComboBox<?>) dialog().lookup("#readerResults")).getItems().size() == 1);
        fx(
            () -> {
              ((ComboBox<?>) dialog().lookup("#readerResults")).getSelectionModel().selectFirst();
              return null;
            });
        await(() -> !((Button) dialog().lookup("#confirm")).isDisabled());
        fx(
            () -> {
              clickBackdrop(dialog());
              return null;
            });
        await(() -> dialog() == null);
      }
      await(
          () ->
              ready()
                  && node("loanHistory") instanceof TableView<?> table
                  && table.getItems().size() == 2);
      capture("history.png");
      verifyTableHeaders("loanHistory");
      fx(
          () -> {
            var table = (TableView<?>) node("loanHistory");
            if (table.getColumns().stream().anyMatch(c -> c.getText().equals("Книга"))
                || node("bookHistory") != null)
              throw new AssertionError("Book history must be embedded and scoped");
            return null;
          });
      if (offline) {
        fx(
            () -> {
              var table = (TableView<?>) node("loanHistory");
              var row =
                  table.lookupAll(".table-row-cell").stream()
                      .filter(
                          n ->
                              n instanceof TableRow<?> r
                                  && r.getItem() instanceof LibraryData.Entry entry
                                  && entry.readerId() != null)
                      .findFirst()
                      .orElseThrow();
              Event.fireEvent(
                  row,
                  new MouseEvent(
                      MouseEvent.MOUSE_CLICKED,
                      1,
                      1,
                      1,
                      1,
                      MouseButton.PRIMARY,
                      2,
                      false,
                      false,
                      false,
                      false,
                      false,
                      false,
                      false,
                      false,
                      false,
                      true,
                      new PickResult(row, 1, 1)));
              return null;
            });
        await(() -> ready() && node("readerTrend") != null && enabled("editReader"));
        openDialog("editReader");
        fx(
            () -> {
              var scene = dialog();
              if (!((TextField) scene.lookup("#fullName")).isEditable())
                throw new AssertionError("Reader name must be editable");
              ((TextField) scene.lookup("#fullName"))
                  .setText("Тестовый Читатель Демонстрация Новый");
              ((TextField) scene.lookup("#phone")).setText("+79141234567");
              ((Button) scene.lookup("#confirmReader")).fire();
              return null;
            });
        await(
            () ->
                ready()
                    && textExists("Тестовый Читатель Демонстрация Новый")
                    && node("readerTrend") != null);
        fx(
            () -> {
              var buttons = stage().getScene().getRoot().lookupAll(".reader-info-reveal");
              var phone =
                  buttons.stream()
                      .map(n -> (Button) n)
                      .filter(b -> b.getAccessibleText().contains("Телефон"))
                      .findFirst()
                      .orElseThrow();
              if (!phone.getText().equals("Показать")) throw new AssertionError("Phone not masked");
              phone.fire();
              if (!phone.getText().equals("+7 (914) 123-45-67"))
                throw new AssertionError("Phone not revealed");
              phone.fire();
              return null;
            });
        fire("historyPeriod");
        await(() -> node("applyRange") != null);
        fx(
            () -> {
              var cancel = (Button) node("cancelRange");
              var apply = (Button) node("applyRange");
              if (cancel.getBoundsInParent().getMaxX() >= apply.getBoundsInParent().getMinX())
                throw new AssertionError("Calendar actions must occupy opposite sides");
              cancel.fire();
              return null;
            });
        await(() -> node("applyRange") == null);
        fire("historyPeriod");
        await(() -> node("applyRange") != null);
        fx(
            () -> {
              var yesterday =
                  java.time.LocalDate.now()
                      .minusDays(1)
                      .format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy"));
              ((TextField) node("rangeFrom")).setText(yesterday);
              ((TextField) node("rangeTo")).setText(yesterday);
              ((Button) node("applyRange")).fire();
              return null;
            });
        await(() -> ready() && listSize("loanHistory") == 0 && node("readerTrend") != null);
        fire("clearHistoryDates");
        await(() -> ready() && listSize("loanHistory") == 1 && node("readerTrend") != null);
        fx(
            () -> {
              Event.fireEvent(
                  stage().getScene().getRoot(),
                  new KeyEvent(
                      KeyEvent.KEY_PRESSED, "", "", KeyCode.ESCAPE, false, false, false, false));
              return null;
            });
        await(() -> ready() && node("copies") != null && listSize("loanHistory") == 2);
        var copyId =
            fx(
                () ->
                    ((LibraryData.Copy) ((TableView<?>) node("copies")).getItems().getFirst())
                        .id());
        openDialog("removeCopy-" + copyId);
        confirmDialog();
        await(() -> ready() && listSize("copies") == 2 && listSize("loanHistory") == 2);
        var historyTable = fx(() -> node("loanHistory"));
        await(
            () ->
                node("loanHistory").lookup(".scroll-bar:vertical") instanceof ScrollBar bar
                    && !bar.isVisible());
        verifyTableEdges("loanHistory", false);
        verifyIndependentResize("loanHistory");
        fx(
            () -> {
              ((TextField) node("historySearch")).setText("Тестовый Читатель");
              return null;
            });
        await(
            () ->
                ready()
                    && listSize("loanHistory") == 1
                    && node("loanHistory").lookup(".match-highlight") != null);
        fx(
            () -> {
              ((TextField) node("historySearch")).clear();
              return null;
            });
        await(() -> ready() && listSize("loanHistory") == 2);
        await(() -> node("historyPagetop") != null && node("historyPagebottom") != null);
        fx(
            () -> {
              if (node("loanHistory") != historyTable)
                throw new AssertionError("Таблица истории пересоздана");
              var page = (TextField) node("historyPagetop");
              page.requestFocus();
              page.setText("999");
              if (listSize("loanHistory") != 0
                  || !((TextField) node("historyPagebottom")).getText().equals("999"))
                throw new AssertionError("Неверная синхронизация страниц истории");
              Event.fireEvent(
                  page,
                  new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.K, false, true, false, false));
              if (!node("historySearch").isFocused())
                throw new AssertionError("Ctrl+K в истории не работает");
              return null;
            });
        await(
            () ->
                ready()
                    && listSize("loanHistory") == 2
                    && ((TextField) node("historyPagetop")).getText().equals("1"));
        fire("navHISTORY");
        await(
            () ->
                ready()
                    && node("loanHistory").lookup(".loan-overdue") != null
                    && node("loanHistory").lookup(".loan-overdue-row") != null
                    && node("loanHistory").lookup(".loan-returned") != null
                    && node("loanHistory").lookup(".late-return") != null
                    && node("loanHistory").lookup(".loan-open") != null);
        capture("history-statuses.png");
        // A one-row page must be sorted against every matching loan, not the current page.
        var fixture = new OfflineLibraryData();
        var sorted =
            fixture.historyPage(
                0,
                0,
                "ALL",
                (DateRangePicker.Range) null,
                "",
                1,
                1,
                java.util.List.of(
                    new LibraryData.HistorySort(LibraryData.HistoryField.BOOK, true)));
        var last =
            fixture.historyPage(
                0,
                0,
                "ALL",
                (DateRangePicker.Range) null,
                "",
                4,
                1,
                java.util.List.of(
                    new LibraryData.HistorySort(LibraryData.HistoryField.BOOK, true)));
        if (sorted.entries().getFirst().bookId() == 4 || last.entries().getFirst().bookId() != 4)
          throw new AssertionError("History pagination is not globally sorted");
      }
      fire("navREADERS");
      await(
          () ->
              ready()
                  && node("readersTable") instanceof TableView<?> table
                  && !table.getItems().isEmpty());
      verifyTableHeaders("readersTable");
      capture("readers.png");
      if (offline) {
        var readerTable = fx(() -> node("readersTable"));
        await(() -> listSize("readersTable") == 50 && textExists("106 записей"));
        await(
            () ->
                node("readersTable").lookup(".scroll-bar:vertical") instanceof ScrollBar bar
                    && bar.isVisible());
        fx(
            () -> {
              ((TableView<?>) node("readersTable")).scrollTo(49);
              return null;
            });
        verifyTableEdges("readersTable", true);
        fx(
            () -> {
              ((TableView<?>) node("readersTable")).scrollTo(0);
              return null;
            });
        fx(
            () -> {
              var target = node("readersTable");
              Event.fireEvent(
                  target,
                  new javafx.scene.input.ScrollEvent(
                      javafx.scene.input.ScrollEvent.SCROLL,
                      20,
                      20,
                      20,
                      20,
                      false,
                      false,
                      false,
                      false,
                      false,
                      false,
                      0,
                      -180,
                      0,
                      -180,
                      javafx.scene.input.ScrollEvent.HorizontalTextScrollUnits.NONE,
                      0,
                      javafx.scene.input.ScrollEvent.VerticalTextScrollUnits.NONE,
                      0,
                      0,
                      new PickResult(target, 20, 20)));
              return null;
            });
        await(
            () ->
                node("readersTable").lookup(".virtual-flow")
                        instanceof javafx.scene.control.skin.VirtualFlow<?> flow
                    && flow.getPosition() > 0.02);
        double height = fx(() -> ((TableView<?>) node("readersTable")).getHeight());
        fx(
            () -> {
              stage().setHeight(1380);
              return null;
            });
        await(() -> ((TableView<?>) node("readersTable")).getHeight() > height + 200);
        capture("readers-wide.png");
        fx(
            () -> {
              stage().setHeight(889);
              return null;
            });
        fx(
            () -> {
              var number = (TextField) node("readerPagetop");
              number.setText("2");
              return null;
            });
        await(
            () ->
                listSize("readersTable") == 50
                    && ((TextField) node("readerPagetop")).getText().equals("2"));
        fx(
            () -> {
              var combo = (ComboBox<Integer>) node("readerSizetop");
              combo.setValue(25);
              if (listSize("readersTable") != 25
                  || !((ComboBox<?>) node("readerSizebottom")).getValue().equals(25))
                throw new AssertionError("Размер страницы не синхронизирован");
              combo.setValue(50);
              var search = (TextField) node("readerSearch");
              search.setText("Тестовый Читатель");
              return null;
            });
        await(
            () ->
                listSize("readersTable") == 1
                    && node("readersTable").lookup(".match-highlight") != null);
        fx(
            () -> {
              ((TextField) node("readerSearch")).clear();
              var number = (TextField) node("readerPagebottom");
              number.requestFocus();
              number.setText("999");
              if (listSize("readersTable") != 0
                  || !((TextField) node("readerPagetop")).getText().equals("999"))
                throw new AssertionError("Неверная синхронизация страниц читателей");
              Event.fireEvent(
                  number,
                  new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.K, false, true, false, false));
              if (!node("readerSearch").isFocused())
                throw new AssertionError("Ctrl+K в читателях не работает");
              return null;
            });
        await(
            () ->
                listSize("readersTable") == 6
                    && ((TextField) node("readerPagetop")).getText().equals("3"));
        fire("navREADERS");
        fx(
            () -> {
              if (node("readersTable") != readerTable)
                throw new AssertionError("Таблица читателей пересоздана");
              return null;
            });
        fx(
            () -> {
              var table = (TableView<LibraryData.ReaderSummary>) node("readersTable");
              table.getColumns().getFirst().setSortType(TableColumn.SortType.ASCENDING);
              table.getSortOrder().add(table.getColumns().getFirst());
              return null;
            });
        fire("lastReadertop");
        await(
            () ->
                listSize("readersTable") == 6
                    && ((TextField) node("readerPagetop")).getText().equals("3"));
        var savedReaders =
            fx(() -> java.util.List.copyOf(((TableView<?>) node("readersTable")).getItems()));
        fx(
            () -> {
              ((TableView<?>) node("readersTable")).getSelectionModel().selectFirst();
              return null;
            });
        fire("openReader");
        await(() -> ready() && node("closeReader") != null && node("loanHistory") != null);
        fire("closeReader");
        await(
            () ->
                ready()
                    && node("readersTable") instanceof TableView<?> table
                    && table.getItems().equals(savedReaders)
                    && !table.getSortOrder().isEmpty()
                    && ((TextField) node("readerPagetop")).getText().equals("3"));
      }
      fx(
          () -> {
            var table = (TableView<?>) node("readersTable");
            table.getSelectionModel().select(table.getItems().size() - 1);
            return null;
          });
      fire("openReader");
      await(
          () ->
              ready()
                  && textExists(
                      offline
                          ? "Тестовый Читатель Демонстрация Новый"
                          : "Тестовый Читатель Демонстрация")
                  && node("loanHistory") instanceof TableView<?> table
                  && table.getItems().size() == 1);
      capture("reader.png");
      verifyTableHeaders("loanHistory");
      if (offline) {
        openDialog("archiveReader");
        confirmDialog();
        await(
            () ->
                ready()
                    && node("readersTable") != null
                    && !textExists("Тестовый Читатель Демонстрация Новый"));
      }
      fire("navSTATS");
      await(() -> ready() && node("trendChart") != null && textExists("Чаще всего выдавали"));
      verifyTableHeaders("popularBooks");
      capture("statistics.png");
      var stockSummary = fx(() -> node("stockChart"));
      if (offline) {
        fx(
            () -> {
              ((TextField) node("popularSearch")).setText("Белые ночи");
              return null;
            });
        await(
            () ->
                listSize("popularBooks") > 0
                    && node("popularBooks").lookup(".match-highlight") != null);
        fx(
            () -> {
              ((TextField) node("popularSearch")).clear();
              return null;
            });
        fx(
            () -> {
              var page = (ScrollPane) stage().getScene().lookup(".page-scroll");
              page.setVvalue(1);
              stage().getScene().getRoot().layout();
              return null;
            });
        capture("statistics-popular.png");
        fx(
            () -> {
              var table = (TableView<?>) node("popularBooks");
              var row =
                  table.lookupAll(".table-row-cell").stream()
                      .filter(n -> n instanceof TableRow<?> r && !r.isEmpty())
                      .findFirst()
                      .orElseThrow();
              Event.fireEvent(
                  row,
                  new MouseEvent(
                      MouseEvent.MOUSE_CLICKED,
                      1,
                      1,
                      1,
                      1,
                      MouseButton.PRIMARY,
                      2,
                      false,
                      false,
                      false,
                      false,
                      false,
                      false,
                      false,
                      false,
                      false,
                      true,
                      new PickResult(row, 1, 1)));
              return null;
            });
        await(() -> ready() && node("copies") != null && node("loanHistory") != null);
        fire("closeBook");
        await(() -> ready() && node("popularBooks") != null);
        stockSummary = fx(() -> node("stockChart"));
        fx(
            () -> {
              var info = new OfflineLibraryData().statistics(DateRangePicker.Range.last(7), false);
              if (info.statistics().days().size() != 168
                  || !info.statistics().days().getFirst().hourly())
                throw new AssertionError("Expected 168 hourly buckets for seven days");
              var canvas = (javafx.scene.canvas.Canvas) node("trendChart").lookup(".trend-plot");
              var point = canvas.localToScene(canvas.getWidth() / 2, canvas.getHeight() / 2);
              var screen = canvas.localToScreen(canvas.getWidth() / 2, canvas.getHeight() / 2);
              Event.fireEvent(
                  canvas,
                  new MouseEvent(
                      MouseEvent.MOUSE_MOVED,
                      point.getX(),
                      point.getY(),
                      screen.getX(),
                      screen.getY(),
                      MouseButton.NONE,
                      0,
                      false,
                      false,
                      false,
                      false,
                      false,
                      false,
                      false,
                      false,
                      false,
                      false,
                      new PickResult(canvas, point.getX(), point.getY())));
              return null;
            });
        await(
            () ->
                Window.getWindows().stream()
                    .filter(Window::isShowing)
                    .anyMatch(
                        w ->
                            w.getScene() != null
                                && w.getScene().lookup(".chart-tooltip-content") != null
                                && w.getScene().lookup(".chart-tooltip-content").isVisible()));
        capture("chart-hover.png");
        fx(
            () -> {
              var canvas = node("trendChart").lookup(".trend-plot");
              Event.fireEvent(
                  canvas,
                  new MouseEvent(
                      MouseEvent.MOUSE_EXITED,
                      0,
                      0,
                      0,
                      0,
                      MouseButton.NONE,
                      0,
                      false,
                      false,
                      false,
                      false,
                      false,
                      false,
                      false,
                      false,
                      false,
                      false,
                      new PickResult(canvas, 0, 0)));
              return null;
            });
      }
      fire("period");
      await(() -> node("rangeFrom") instanceof TextField);
      await(
          () ->
              Window.getWindows().stream()
                  .filter(w -> w instanceof PopupWindow && w.isShowing())
                  .filter(w -> w.getScene() != null)
                  .map(w -> w.getScene().lookup(".date-popover"))
                  .filter(java.util.Objects::nonNull)
                  .anyMatch(node -> node.getOpacity() > .99));
      capturePopup("date-range.png", "rangeFrom");
      if (offline) {
        var date = "01.12.2026";
        verifyRangeLabels();
        if (!DateRangePicker.parse(date, false).toLocalTime().equals(java.time.LocalTime.MIDNIGHT)
            || !DateRangePicker.parse(date, true)
                .toLocalTime()
                .equals(java.time.LocalTime.of(23, 59)))
          throw new AssertionError("Default range times are incorrect");
        fx(
            () -> {
              ((Button) node("previousMonth")).fire();
              return null;
            });
        await(
            () ->
                Window.getWindows().stream()
                    .filter(Window::isShowing)
                    .filter(w -> w.getScene() != null)
                    .map(w -> w.getScene().lookup(".date-popover"))
                    .filter(java.util.Objects::nonNull)
                    .anyMatch(p -> p.lookupAll(".calendar-month").size() == 1));
        fx(
            () -> {
              ((Button) node("nextMonth")).fire();
              return null;
            });
        await(() -> node("date-" + java.time.LocalDate.now().withDayOfMonth(1)) != null);
        fx(
            () -> {
              var today = java.time.LocalDate.now();
              var first = today.minusDays(8);
              var last = today.minusDays(4);
              var format = java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy");
              ((TextField) node("rangeFrom")).setText(format.format(first));
              ((TextField) node("rangeTo")).setText(format.format(last));
              ((Button) node("date-" + today)).fire();
              var from = DateRangePicker.parse(((TextField) node("rangeFrom")).getText(), false);
              var to = DateRangePicker.parse(((TextField) node("rangeTo")).getText(), true);
              if (!from.toLocalDate().equals(first) || !to.toLocalDate().equals(today))
                throw new AssertionError("Calendar range discarded on extension");
              ((Button) node("date-" + today)).fire();
              if (!DateRangePicker.parse(((TextField) node("rangeFrom")).getText(), false)
                  .toLocalDate()
                  .equals(today))
                throw new AssertionError("Repeated date click did not collapse range");
              for (int i = 0; i < 6; i++) ((Button) node("previousMonth")).fire();
              return null;
            });
        await(
            () ->
                node("date-" + java.time.LocalDate.now().minusMonths(6).withDayOfMonth(1)) != null);
        await(
            () ->
                Window.getWindows().stream()
                    .filter(Window::isShowing)
                    .map(w -> w.getScene() == null ? null : w.getScene().lookup(".date-popover"))
                    .filter(java.util.Objects::nonNull)
                    .anyMatch(p -> p.lookupAll(".calendar-month").size() == 1));
        fx(
            () -> {
              var popup =
                  Window.getWindows().stream()
                      .filter(Window::isShowing)
                      .map(w -> w.getScene() == null ? null : w.getScene().lookup(".date-popover"))
                      .filter(java.util.Objects::nonNull)
                      .findFirst()
                      .orElseThrow();
              var adjacent =
                  popup.lookupAll(".calendar-outside").stream()
                      .filter(n -> n instanceof Button b && !b.isDisabled())
                      .map(n -> (Button) n)
                      .findFirst()
                      .orElseThrow();
              var selected = java.time.LocalDate.parse(adjacent.getId().substring(5));
              adjacent.fire();
              ((Button) node("date-" + selected)).fire();
              if (!DateRangePicker.parse(((TextField) node("rangeFrom")).getText(), false)
                      .toLocalDate()
                      .equals(selected)
                  || !DateRangePicker.parse(((TextField) node("rangeTo")).getText(), true)
                      .toLocalDate()
                      .equals(selected))
                throw new AssertionError("Adjacent-month selection is not interactive");
              return null;
            });
        fx(
            () -> {
              ((Button) node("minutes60")).fire();
              ((Button) node("applyRange")).fire();
              return null;
            });
        await(() -> ready() && ((Button) node("period")).getText().equals("Последний час"));
        fire("period");
        await(
            () ->
                node("minutes60") != null
                    && node("minutes60").getStyleClass().contains("range-current"));
      }
      fx(
          () -> {
            var today = java.time.LocalDate.now();
            var format = java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy");
            ((TextField) node("rangeFrom")).setText(format.format(today.minusDays(4)));
            ((TextField) node("rangeTo")).setText(format.format(today));
            ((Button) node("applyRange")).fire();
            return null;
          });
      await(() -> ready() && ((Button) node("period")).getText().contains("—"));
      String periodBeforeDrag = fx(() -> ((Button) node("period")).getText());
      fx(
          () -> {
            var canvas = findCanvas(node("trendChart"));
            stage().getScene().getRoot().applyCss();
            stage().getScene().getRoot().layout();
            double start = 10;
            double end = canvas.getWidth() * .52;
            for (var type :
                java.util.List.of(
                    MouseEvent.MOUSE_PRESSED,
                    MouseEvent.MOUSE_DRAGGED,
                    MouseEvent.MOUSE_RELEASED)) {
              double x = type == MouseEvent.MOUSE_PRESSED ? start : end;
              var point = canvas.localToScene(x, 30);
              var screen = canvas.localToScreen(x, 30);
              Event.fireEvent(
                  canvas,
                  new MouseEvent(
                      type,
                      point.getX(),
                      point.getY(),
                      screen.getX(),
                      screen.getY(),
                      MouseButton.PRIMARY,
                      1,
                      false,
                      false,
                      false,
                      false,
                      type != MouseEvent.MOUSE_RELEASED,
                      false,
                      false,
                      false,
                      false,
                      true,
                      new PickResult(canvas, point.getX(), point.getY())));
            }
            return null;
          });
      await(() -> ready() && !((Button) node("period")).getText().equals(periodBeforeDrag));
      if (offline && fx(() -> node("stockChart")) != stockSummary)
        throw new AssertionError("Stock summary was rebuilt on date change");
      fx(
          () -> {
            stage().setWidth(710);
            stage().setHeight(810);
            return null;
          });
      await(
          () ->
              ready()
                  && node("chartGrid") instanceof ResponsiveColumns grid
                  && !grid.isWide()
                  && node("popularBooks")
                          .localToScene(node("popularBooks").getLayoutBounds())
                          .getMinY()
                      >= grid.localToScene(grid.getLayoutBounds()).getMaxY());
      capture("narrow.png");
      openDialog("navAddBook");
      captureDialog("book-form.png");
      fillForm(
          java.util.Map.of(
              "title",
              "Учебная карточка",
              "author",
              "Автор для приёмки",
              "publicationYear",
              "2024",
              "genre",
              "Тест"));
      await(() -> ready() && textExists("Учебная карточка") && enabled("archiveBook"));
      openDialog("navDeleteBook");
      confirmDialog();
      await(() -> ready() && textExists("В архиве"));
      if (offline) {
        OfflineDesk.FIXTURE.historyUnavailable = true;
        fire("navHISTORY");
        await(() -> ready() && textExists("История недоступна"));
        var placeholder =
            fx(
                () -> {
                  var table = (TableView<?>) node("loanHistory");
                  return new Object[] {table.getPlaceholder(), table.getHeight()};
                });
        fx(
            () -> {
              ((TextField) node("historySearch")).setText("тест");
              return null;
            });
        await(() -> ready() && textExists("История недоступна"));
        fx(
            () -> {
              var table = (TableView<?>) node("loanHistory");
              if (table.getPlaceholder() != placeholder[0]
                  || !close(table.getHeight(), (double) placeholder[1]))
                throw new AssertionError("Unavailable history changed layout on search");
              return null;
            });
        fire("navHOME");
        await(() -> ready() && node("homeGreeting") != null);
        fx(
            () -> {
              var query = (TextField) node("query");
              query.clear();
              query.requestFocus();
              return null;
            });
        fire("search");
        await(() -> node("clearSearchHistory") instanceof Button button && button.isVisible());
        fx(
            () -> {
              ((Button) node("clearSearchHistory")).fire();
              return null;
            });
        await(() -> node("clearSearchHistory") == null);
        fire("search");
        await(() -> node("searchResults") == null && !textExists("Недавние поиски"));
        fire("clearRecentBooks");
        await(() -> textExists("Недавних книг пока нет"));
      }
      System.out.println(
          "PASS: навигация, поиск и очистка, фильтр наличия, ближайший возврат, недавние книги, "
              + "выдача, возврат, история, статистика, узкая компоновка, добавление и архивация");
    } finally {
      Platform.exit();
      launched.join(6000);
    }
  }

  public static class OfflineDesk extends Desk {
    static final OfflineLibraryData FIXTURE = new OfflineLibraryData();

    public OfflineDesk() {
      super(FIXTURE);
    }
  }

  private static void verifyRangeLabels() {
    var today = java.time.LocalDate.of(2026, 12, 5);
    var start = java.time.LocalDate.of(2026, 10, 15);
    var end = java.time.LocalDate.of(2026, 10, 18);
    java.util.Map<DateRangePicker.Range, String> samples =
        java.util.Map.of(
            new DateRangePicker.Range(start, end), "15 окт — 18 окт",
            new DateRangePicker.Range(start.atTime(22, 34), end.atTime(23, 59)),
                "15 окт, 22:34 — 18 окт",
            new DateRangePicker.Range(start.minusYears(1), end), "15 окт, 2025 — 18 окт",
            new DateRangePicker.Range(start.minusYears(1).atTime(22, 34), end.atTime(16, 5)),
                "15 окт, 2025, 22:34 — 18 окт, 16:05",
            new DateRangePicker.Range(today.minusDays(4), today), "1 дек — Сегодня",
            new DateRangePicker.Range(today.minusDays(4).atStartOfDay(), today.atTime(12, 30)),
                "1 дек — Сегодня, 12:30",
            new DateRangePicker.Range(today, today), "Сегодня",
            new DateRangePicker.Range(today.atTime(9, 0), today.atTime(12, 30)),
                "Сегодня, 09:00 — Сегодня, 12:30");
    for (var entry : samples.entrySet()) {
      var actual = DateRangePicker.formatRange(entry.getKey(), today);
      if (!entry.getValue().equals(actual))
        throw new AssertionError("Unexpected range label: " + actual);
    }
    for (var preset : DateRangePicker.Preset.values())
      if (!DateRangePicker.formatRange(preset.range(), today).equals(preset.title))
        throw new AssertionError("Preset title lost: " + preset);
  }

  private static void verifyTableHeaders(String id) throws Exception {
    fx(
        () -> {
          var table = (TableView<?>) node(id);
          if (table.lookup(".table-settings-button") == null)
            throw new AssertionError("Missing column settings");
          for (var column : table.getColumns()) {
            if (column.isSortable()
                && (!(column.getGraphic() instanceof javafx.scene.Group indicator)
                    || indicator.getChildren().size() != 2))
              throw new AssertionError("Отсутствуют стрелки сортировки: " + column.getText());
            if (column.isReorderable()) throw new AssertionError("Колонка перемещаема");
          }
          return null;
        });
  }

  private static void clickRow(Node row, int count) {
    Event.fireEvent(
        row,
        new MouseEvent(
            MouseEvent.MOUSE_CLICKED,
            1,
            1,
            1,
            1,
            MouseButton.PRIMARY,
            count,
            false,
            false,
            false,
            false,
            false,
            false,
            false,
            false,
            false,
            true,
            new PickResult(row, 1, 1)));
  }

  private static void verifyColumnSettings(String id) throws Exception {
    fx(
        () -> {
          ((Button) node(id).lookup(".table-settings-button")).fire();
          return null;
        });
    await(
        () ->
            Window.getWindows().stream()
                .filter(Window::isShowing)
                .anyMatch(
                    w ->
                        w.getScene() != null
                            && w.getScene().lookup(".column-settings-check") != null));
    capturePopup("column-settings.png", null);
    fx(
        () -> {
          var table = (TableView<?>) node(id);
          var popup =
              Window.getWindows().stream()
                  .filter(Window::isShowing)
                  .filter(
                      w ->
                          w.getScene() != null
                              && w.getScene().lookup(".column-settings-check") != null)
                  .findFirst()
                  .orElseThrow();
          var checks =
              popup.getScene().getRoot().lookupAll(".column-settings-check").stream()
                  .map(n -> (CheckBox) n)
                  .toList();
          for (var check : checks) if (check.isSelected() && !check.isDisabled()) check.fire();
          if (table.getVisibleLeafColumns().size() != 1
              || checks.stream().filter(CheckBox::isSelected).noneMatch(CheckBox::isDisabled))
            throw new AssertionError("Last visible column must be protected");
          for (var check : checks) if (!check.isSelected()) check.fire();
          if (table.getVisibleLeafColumns().size() != table.getColumns().size())
            throw new AssertionError("Cannot restore columns");
          popup.hide();
          return null;
        });
  }

  private static void verifyTableEdges(String id, boolean verticalScrollbar) throws Exception {
    var last = javafx.css.PseudoClass.getPseudoClass("last-data-row");
    await(
        () ->
            node(id).lookupAll(".table-row-cell").stream()
                .anyMatch(row -> row.getPseudoClassStates().contains(last)));
    fx(
        () -> {
          var table = (TableView<?>) node(id);
          table.applyCss();
          var row =
              table.lookupAll(".table-row-cell").stream()
                  .filter(n -> n.getPseudoClassStates().contains(last))
                  .map(n -> (TableRow<?>) n)
                  .findFirst()
                  .orElseThrow();
          var inset = row.getBackground().getFills().getFirst().getInsets();
          if (!verticalScrollbar && !scrollbarVisible(id, javafx.geometry.Orientation.HORIZONTAL)) {
            var tableBounds = table.localToScene(table.getLayoutBounds());
            var rowBounds = row.localToScene(row.getLayoutBounds());
            double left = rowBounds.getMinX() - tableBounds.getMinX() + inset.getLeft();
            double bottom = tableBounds.getMaxY() - rowBounds.getMaxY() + inset.getBottom();
            if (Math.abs(left - bottom) > .6)
              throw new AssertionError("Unequal row gaps: " + left + ", " + bottom);
          }
          if (inset.getLeft() != 2 || inset.getRight() != (verticalScrollbar ? 8 : 2))
            throw new AssertionError("Wrong row insets: " + inset);
          for (var cell : row.lookupAll(".table-cell")) {
            var border = ((TableCell<?, ?>) cell).getBorder();
            if (border != null
                && border.getStrokes().stream()
                    .anyMatch(
                        stroke ->
                            !javafx.scene.paint.Color.TRANSPARENT.equals(stroke.getBottomStroke())
                                && stroke.getWidths().getBottom() > 0))
              throw new AssertionError("Last data row has a bottom separator");
          }
          return null;
        });
  }

  private static void verifyIndependentResize(String id) throws Exception {
    await(() -> !node(id).lookupAll(".column-width-handle").isEmpty());
    verifyDividerAnimation(id);
    var before =
        fx(
            () -> {
              var table = (TableView<?>) node(id);
              var handle =
                  table.lookupAll(".column-width-handle").stream()
                      .filter(
                          n ->
                              n.getProperties().get("TableColumn") == table.getColumns().getFirst())
                      .map(n -> (javafx.scene.shape.Rectangle) n)
                      .findFirst()
                      .orElseThrow();
              var widths = table.getColumns().stream().mapToDouble(TableColumn::getWidth).toArray();
              var bounds = handle.localToScene(handle.getBoundsInLocal());
              double x = bounds.getCenterX(), y = bounds.getCenterY();
              dragHandle(handle, MouseEvent.MOUSE_PRESSED, x, y, true);
              dragHandle(handle, MouseEvent.MOUSE_DRAGGED, x + 160, y, true);
              dragHandle(handle, MouseEvent.MOUSE_RELEASED, x + 160, y, false);
              for (int i = 1; i < widths.length; i++)
                if (Math.abs(widths[i] - table.getColumns().get(i).getWidth()) > .01)
                  throw new AssertionError("Neighbouring column changed width");
              if (Math.abs(widths[0] + 160 - table.getColumns().getFirst().getWidth()) > .01)
                throw new AssertionError("Selected column did not resize");
              return widths;
            });
    await(() -> scrollbarVisible(id, javafx.geometry.Orientation.HORIZONTAL));
    await(() -> !scrollbarVisible(id, javafx.geometry.Orientation.VERTICAL));
    verifyTableEdges(id, false);
    fx(
        () -> {
          var table = (TableView<?>) node(id);
          var actual = table.getColumns().stream().mapToDouble(TableColumn::getWidth).toArray();
          for (int i = 0; i < before.length; i++) {
            double expected = before[i] + (i == 0 ? 160 : 0);
            if (Math.abs(expected - actual[i]) > .01)
              throw new AssertionError("Wrong column widths after layout");
          }
          return null;
        });
    capture("history-horizontal-scroll.png");
    var scrolled =
        fx(
            () -> {
              var table = (TableView<?>) node(id);
              var column = table.getColumns().getFirst();
              var handle =
                  table.lookupAll(".column-width-handle").stream()
                      .filter(n -> n.getProperties().get("TableColumn") == column)
                      .findFirst()
                      .orElseThrow();
              var line =
                  table.lookupAll(".column-divider-line").stream()
                      .filter(n -> n.getProperties().get("TableColumn") == column)
                      .findFirst()
                      .orElseThrow();
              var bar =
                  table.lookupAll(".scroll-bar").stream()
                      .filter(
                          n ->
                              n instanceof ScrollBar b
                                  && b.getOrientation() == javafx.geometry.Orientation.HORIZONTAL
                                  && b.isVisible())
                      .map(n -> (ScrollBar) n)
                      .findFirst()
                      .orElseThrow();
              double initialX = line.localToScene(line.getBoundsInLocal()).getCenterX();
              var gear = table.lookup(".table-settings-button");
              double gearX = gear.localToScene(gear.getBoundsInLocal()).getCenterX();
              bar.setValue(bar.getMax());
              return new Object[] {handle, line, initialX, bar, gear, gearX};
            });
    await(
        () -> {
          var handle = (Node) scrolled[0];
          var line = (Node) scrolled[1];
          double x = line.localToScene(line.getBoundsInLocal()).getCenterX();
          var gear = (Node) scrolled[4];
          return x < (double) scrolled[2] - 10
              && Math.abs(
                      gear.localToScene(gear.getBoundsInLocal()).getCenterX()
                          - (double) scrolled[5])
                  < 1
              && Math.abs(x - handle.localToScene(handle.getBoundsInLocal()).getCenterX()) < 2;
        });
    fx(
        () -> {
          ((ScrollBar) scrolled[3]).setValue(0);
          resizeFirst((TableView<?>) node(id), -160);
          return null;
        });
    await(() -> !scrollbarVisible(id, javafx.geometry.Orientation.HORIZONTAL));
  }

  private static void verifyDividerAnimation(String id) throws Exception {
    var handle =
        fx(
            () -> {
              var table = (TableView<?>) node(id);
              return table.lookupAll(".column-width-handle").stream()
                  .filter(
                      n -> n.getProperties().get("TableColumn") == table.getColumns().getFirst())
                  .map(n -> (javafx.scene.shape.Rectangle) n)
                  .findFirst()
                  .orElseThrow();
            });
    var line =
        fx(
            () ->
                node(id).lookupAll(".column-divider-line").stream()
                    .filter(
                        n ->
                            n.getProperties().get("TableColumn")
                                == handle.getProperties().get("TableColumn"))
                    .map(n -> (javafx.scene.shape.Rectangle) n)
                    .findFirst()
                    .orElseThrow());
    fx(
        () -> {
          dragHandle(handle, MouseEvent.MOUSE_EXITED, 0, 0, false);
          return null;
        });
    await(() -> close(line.getWidth(), 1) && close(line.getHeight(), 21));
    fx(
        () -> {
          var bounds = handle.localToScene(handle.getBoundsInLocal());
          dragHandle(
              handle, MouseEvent.MOUSE_ENTERED, bounds.getCenterX(), bounds.getCenterY(), false);
          if (close(line.getHeight(), handle.getHeight()))
            throw new AssertionError("Divider expands instantly");
          return null;
        });
    await(() -> line.getHeight() > 21.1 && line.getHeight() < handle.getHeight() - .1);
    await(
        () ->
            close(line.getWidth(), 2)
                && close(line.getHeight(), handle.getHeight())
                && javafx.scene.paint.Color.web("#0069e9").equals(line.getFill()));
    capture("column-divider-active.png");
    fx(
        () -> {
          dragHandle(handle, MouseEvent.MOUSE_EXITED, 0, 0, false);
          if (close(line.getHeight(), 21)) throw new AssertionError("Divider collapses instantly");
          return null;
        });
    await(() -> close(line.getWidth(), 1) && close(line.getHeight(), 21));
  }

  private static boolean close(double actual, double expected) {
    return Math.abs(actual - expected) < .02;
  }

  private static void verifyWindowResize(String navigation, String id, double width)
      throws Exception {
    fire("navHOME");
    fx(
        () -> {
          stage().setMaximized(false);
          stage().setWidth(width);
          stage().setHeight(850);
          return null;
        });
    await(() -> Math.abs(stage().getWidth() - width) < 10);
    fire(navigation);
    await(() -> ready() && listSize(id) > 0);
    double before = fx(() -> ((TableView<?>) node(id)).getWidth());
    fx(
        () -> {
          stage().setMaximized(true);
          return null;
        });
    await(() -> stage().isMaximized() && ((TableView<?>) node(id)).getWidth() > before);
    Thread.sleep(250);
    try {
      await(() -> !scrollbarVisible(id, javafx.geometry.Orientation.HORIZONTAL));
      fx(
          () -> {
            var table = (TableView<?>) node(id);
            double flowWidth = table.lookup(".virtual-flow").getLayoutBounds().getWidth();
            double available =
                flowWidth - (scrollbarVisible(id, javafx.geometry.Orientation.VERTICAL) ? 13 : 0);
            double columns =
                table.getVisibleLeafColumns().stream().mapToDouble(TableColumn::getWidth).sum();
            if (columns > available + .5)
              throw new AssertionError("Columns overflow the maximized viewport");
            return null;
          });
    } catch (AssertionError failure) {
      fx(
          () -> {
            var table = (TableView<?>) node(id);
            System.out.println(
                id
                    + ": width="
                    + table.getWidth()
                    + ", columns="
                    + table.getVisibleLeafColumns().stream()
                        .mapToDouble(TableColumn::getWidth)
                        .sum()
                    + ", flow="
                    + table.lookup(".virtual-flow").getLayoutBounds()
                    + ", state="
                    + table.getPseudoClassStates());
            return null;
          });
      throw failure;
    } finally {
      fx(
          () -> {
            stage().setMaximized(false);
            stage().setWidth(1296);
            stage().setHeight(889);
            return null;
          });
      await(() -> stage().getScene().getWidth() < 1400);
    }
  }

  @SuppressWarnings("unchecked")
  private static void verifyLargeHistoryResize() throws Exception {
    fire("navHISTORY");
    await(() -> ready() && listSize("loanHistory") > 0);
    fx(
        () -> {
          var table = (TableView<LibraryData.Entry>) node("loanHistory");
          var source = java.util.List.copyOf(table.getItems());
          var rows = new java.util.ArrayList<LibraryData.Entry>();
          for (int i = 0; i < 50; i++) rows.add(source.get(i % source.size()));
          TableStyle.updateRows(table, rows);
          stage().setWidth(1000);
          return null;
        });
    await(() -> scrollbarVisible("loanHistory", javafx.geometry.Orientation.VERTICAL));
    fx(
        () -> {
          stage().setMaximized(true);
          return null;
        });
    await(
        () ->
            stage().isMaximized()
                && !scrollbarVisible("loanHistory", javafx.geometry.Orientation.HORIZONTAL));
    fx(
        () -> {
          stage().setMaximized(false);
          stage().setWidth(1296);
          stage().setHeight(889);
          return null;
        });
    await(() -> stage().getScene().getWidth() < 1400);
  }

  private static void verifyManualResizeThenMaximize() throws Exception {
    fire("navHOME");
    fx(
        () -> {
          stage().setWidth(1000);
          stage().setHeight(700);
          return null;
        });
    await(() -> stage().getWidth() < 1100);
    fire("navREADERS");
    await(() -> ready() && listSize("readersTable") == 50);
    var before =
        fx(
            () -> {
              var table = (TableView<?>) node("readersTable");
              resizeFirst(table, 160);
              return table.getVisibleLeafColumns().stream()
                  .mapToDouble(TableColumn::getWidth)
                  .toArray();
            });
    await(() -> scrollbarVisible("readersTable", javafx.geometry.Orientation.HORIZONTAL));
    fx(
        () -> {
          stage().setMaximized(true);
          return null;
        });
    await(
        () ->
            stage().isMaximized()
                && !scrollbarVisible("readersTable", javafx.geometry.Orientation.HORIZONTAL));
    fx(
        () -> {
          var table = (TableView<?>) node("readersTable");
          var after =
              table.getVisibleLeafColumns().stream().mapToDouble(TableColumn::getWidth).toArray();
          if (!java.util.Arrays.equals(before, after))
            throw new AssertionError("Maximizing changed manually sized columns");
          stage().setMaximized(false);
          stage().setWidth(1000);
          stage().setHeight(700);
          return null;
        });
    await(
        () ->
            stage().getWidth() < 1100
                && scrollbarVisible("readersTable", javafx.geometry.Orientation.HORIZONTAL));
    fx(
        () -> {
          stage().setWidth(1296);
          stage().setHeight(889);
          return null;
        });
    await(() -> stage().getScene().getWidth() < 1400);
  }

  private static boolean scrollbarVisible(String id, javafx.geometry.Orientation orientation) {
    return node(id).lookupAll(".scroll-bar").stream()
        .filter(n -> n instanceof ScrollBar bar && bar.getOrientation() == orientation)
        .anyMatch(n -> n.isVisible() && n.getOpacity() > 0);
  }

  private static <T> void resizeFirst(TableView<T> table, double delta) {
    if (!table.resizeColumn(table.getColumns().getFirst(), delta))
      throw new AssertionError("Column resize rejected");
  }

  private static void dragHandle(
      Node handle, javafx.event.EventType<MouseEvent> type, double x, double y, boolean pressed) {
    Event.fireEvent(
        handle,
        new MouseEvent(
            type,
            x,
            y,
            x,
            y,
            MouseButton.PRIMARY,
            1,
            false,
            false,
            false,
            false,
            pressed,
            false,
            false,
            false,
            false,
            false,
            new PickResult(handle, x, y)));
  }

  private static double searchEdgeGap(boolean first) {
    var list = node("searchResults");
    if (list == null
        || !(list.lookup(".virtual-flow") instanceof javafx.scene.control.skin.VirtualFlow<?> flow))
      return Double.NaN;
    var cell = first ? flow.getFirstVisibleCell() : flow.getLastVisibleCell();
    if (cell == null || cell.isEmpty()) return Double.NaN;
    var frame = list.localToScene(list.getLayoutBounds());
    var row = cell.localToScene(cell.getLayoutBounds());
    return first ? row.getMinY() - frame.getMinY() : frame.getMaxY() - row.getMaxY();
  }

  private static void verifyFont(
      javafx.scene.text.Font actual, javafx.scene.text.FontWeight weight) {
    var expected = javafx.scene.text.Font.font("Segoe UI", weight, actual.getSize());
    if (!expected.getName().equals(actual.getName()))
      throw new AssertionError(
          "Expected font " + expected.getName() + ", actual " + actual.getName());
  }

  private static void search(String text) throws Exception {
    fx(
        () -> {
          ((TextField) stage().getScene().lookup("#query")).setText(text);
          button("search").fire();
          return null;
        });
  }

  private static void fire(String id) throws Exception {
    fx(
        () -> {
          button(id).fire();
          return null;
        });
  }

  private static void openDialog(String id) throws Exception {
    fx(
        () -> {
          button(id).fire();
          return null;
        },
        false);
    await(
        () ->
            dialog() != null
                && dialog().lookup("#dialogCard") instanceof DialogPane
                && dialog().getOpacity() > .99);
    fx(
        () -> {
          verifyOverlayBounds(stage(), dialog());
          var pane = (DialogPane) dialog().lookup("#dialogCard");
          var body = (javafx.scene.layout.Region) pane.lookup(".dialog-body");
          var footer = (javafx.scene.layout.HBox) pane.lookup(".dialog-actions");
          if (body == null
              || pane.getBackground().getFills().size() != 2
              || body.getBackground().getFills().size() != 2)
            throw new AssertionError("Missing double dialog outline");
          var cancel = (Button) footer.lookup(".dialog-cancel");
          var confirm = (Button) footer.lookup(".dialog-confirm");
          if (cancel == null
              || confirm == null
              || cancel.getBoundsInParent().getMinX() > 2
              || Math.abs(footer.getWidth() - confirm.getBoundsInParent().getMaxX()) > 2)
            throw new AssertionError("Dialog actions must be at opposite edges");
          return null;
        });
  }

  private static void verifyOverlayBounds(Window owner, javafx.scene.layout.Region overlay) {
    var expected = owner.getScene();
    var actual = overlay;
    var expectedOrigin = expected.getRoot().localToScreen(0, 0);
    var actualOrigin = actual.localToScreen(0, 0);
    if (expectedOrigin.distance(actualOrigin) > 2
        || Math.abs(expected.getWidth() - actual.getWidth()) > 1
        || Math.abs(expected.getHeight() - actual.getHeight()) > 1) {
      throw new AssertionError(
          "Границы фонового слоя не совпадают с клиентской областью: "
              + expectedOrigin
              + " / "
              + actualOrigin
              + ", "
              + expected.getWidth()
              + "x"
              + expected.getHeight()
              + " / "
              + actual.getWidth()
              + "x"
              + actual.getHeight());
    }
  }

  private static void fillForm(java.util.Map<String, String> values) throws Exception {
    fx(
        () -> {
          var scene = dialog();
          values.forEach((key, value) -> ((TextField) scene.lookup("#" + key)).setText(value));
          ((Button) scene.lookup("#confirm")).fire();
          return null;
        });
  }

  private static void confirmDialog() throws Exception {
    fx(
        () -> {
          var pane = (DialogPane) dialog().lookup("#dialogCard");
          ((Button) pane.lookupButton(ButtonType.OK)).fire();
          return null;
        });
  }

  private static void clickBackdrop(Node window) {
    var backdrop = window.lookup("#dialogBackdrop");
    Event.fireEvent(
        backdrop,
        new MouseEvent(
            MouseEvent.MOUSE_PRESSED,
            5,
            5,
            5,
            5,
            MouseButton.PRIMARY,
            1,
            false,
            false,
            false,
            false,
            true,
            false,
            false,
            false,
            false,
            true,
            new PickResult(backdrop, 5, 5)));
  }

  private static void capture(String name) throws Exception {
    var folder = System.getenv("LIBRARY_CAPTURE_DIR");
    if (folder != null)
      fx(
          () -> {
            snapshot(Path.of(folder, name));
            return null;
          });
  }

  private static void snapshot(Path file) throws Exception {
    snapshot(stage().getScene(), file);
  }

  private static void captureDialog(String name) throws Exception {
    var folder = System.getenv("LIBRARY_CAPTURE_DIR");
    if (folder != null)
      fx(
          () -> {
            snapshot(dialog().getScene(), Path.of(folder, name));
            return null;
          });
  }

  private static void capturePopup(String name, String id) throws Exception {
    var folder = System.getenv("LIBRARY_CAPTURE_DIR");
    if (folder != null)
      fx(
          () -> {
            var window =
                Window.getWindows().stream()
                    .filter(w -> w instanceof PopupWindow && w.isShowing())
                    .filter(
                        w ->
                            w.getScene() != null
                                && (id == null || w.getScene().lookup("#" + id) != null))
                    .findFirst()
                    .orElseThrow();
            snapshot(window.getScene(), Path.of(folder, name));
            return null;
          });
  }

  private static void snapshot(javafx.scene.Scene scene, Path file) throws Exception {
    Files.createDirectories(file.getParent());
    scene.getRoot().applyCss();
    scene.getRoot().layout();
    var image = scene.snapshot(null);
    int width = (int) image.getWidth(), height = (int) image.getHeight();
    var pixels = new int[width * height];
    image
        .getPixelReader()
        .getPixels(0, 0, width, height, PixelFormat.getIntArgbInstance(), pixels, 0, width);
    var out = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
    out.setRGB(0, 0, width, height, pixels, 0, width);
    ImageIO.write(out, "PNG", file.toFile());
  }

  private static int listSize(String id) {
    var value = node(id);
    return value instanceof ListView<?> list
        ? list.getItems().size()
        : value instanceof TableView<?> table ? table.getItems().size() : -1;
  }

  private static javafx.scene.layout.Region registrationDialog() {
    return overlays().stream()
        .filter(layer -> layer.lookup("#confirmReader") != null)
        .findFirst()
        .orElse(null);
  }

  private static javafx.scene.canvas.Canvas findCanvas(Node node) {
    if (node instanceof javafx.scene.canvas.Canvas canvas) return canvas;
    if (node instanceof javafx.scene.Parent parent)
      for (var child : parent.getChildrenUnmodifiable()) {
        var canvas = findCanvas(child);
        if (canvas != null) return canvas;
      }
    return null;
  }

  private static boolean ready() {
    var status = node("busy");
    return status != null && !status.isVisible();
  }

  private static boolean textExists(String text) {
    return Window.getWindows().stream()
        .filter(Window::isShowing)
        .filter(w -> w.getScene() != null)
        .flatMap(w -> w.getScene().getRoot().lookupAll(".label").stream())
        .anyMatch(node -> node instanceof Label label && text.equals(label.getText()));
  }

  private static boolean enabled(String id) {
    return button(id) != null && !button(id).isDisabled();
  }

  private static Node node(String id) {
    if (id.equals("issue") || id.equals("receive")) {
      var copies = stage().getScene().lookup("#copies");
      if (copies instanceof TableView<?> table && !table.getItems().isEmpty()) {
        // Actions belong to rows even when the freshly opened table has no selection.
        var selected = table.getSelectionModel().getSelectedItem();
        var copy = (LibraryData.Copy) (selected == null ? table.getItems().getFirst() : selected);
        return table.lookup("#" + id + "-" + copy.id());
      }
    }
    var root = stage().getScene().lookup("#" + id);
    if (root != null) return root;
    return Window.getWindows().stream()
        .filter(w -> w instanceof PopupWindow && w.isShowing())
        .filter(w -> w.getScene() != null)
        .map(w -> w.getScene().lookup("#" + id))
        .filter(java.util.Objects::nonNull)
        .findFirst()
        .orElse(null);
  }

  private static Button button(String id) {
    if (id.equals("issue") || id.equals("receive")) return (Button) node(id);
    return (Button) stage().getScene().lookup("#" + id);
  }

  private static Stage stage() {
    return Window.getWindows().stream()
        .filter(
            w ->
                w instanceof Stage s
                    && s.getTitle() != null
                    && s.getTitle().startsWith("Библиотека"))
        .map(Stage.class::cast)
        .findFirst()
        .orElse(null);
  }

  private static java.util.List<javafx.scene.layout.Region> overlays() {
    return stage().getScene().getRoot().getChildrenUnmodifiable().stream()
        .filter(node -> "dialogOverlay".equals(node.getId()))
        .map(javafx.scene.layout.Region.class::cast)
        .toList();
  }

  private static javafx.scene.layout.Region dialog() {
    return overlays().stream().findFirst().orElse(null);
  }

  private static void await(BooleanSupplier predicate) throws Exception {
    long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(18);
    while (System.nanoTime() < end) {
      try {
        if (fx(predicate::getAsBoolean)) return;
      } catch (IllegalStateException ex) {
        /* JavaFX запускается. */
      }
      Thread.sleep(100);
    }
    capture("failed.png");
    String state =
        fx(
            () -> {
              var status = node("status");
              var notice = node("notice");
              return (status instanceof Label label ? label.getText() : "")
                  + " "
                  + (notice instanceof Label label ? label.getText() : "");
            });
    throw new AssertionError("Не достигнуто ожидаемое состояние JavaFX. " + state);
  }

  private static <T> T fx(Callable<T> action) throws Exception {
    return fx(action, true);
  }

  private static <T> T fx(Callable<T> action, boolean wait) throws Exception {
    var task = new FutureTask<T>(action);
    Platform.runLater(task);
    return wait ? task.get(10, TimeUnit.SECONDS) : null;
  }
}
