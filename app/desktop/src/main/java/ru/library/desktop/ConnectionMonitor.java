package ru.library.desktop;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.util.Duration;

final class ConnectionMonitor implements AutoCloseable {
  record State(boolean catalog, boolean circulation) {
    boolean healthy() {
      return catalog && circulation;
    }

    String description() {
      if (!catalog && !circulation) return "Каталог и сервис выдачи недоступны.";
      return catalog ? "Сервис выдачи недоступен." : "Каталог недоступен.";
    }
  }

  private final LibraryBackend data;
  private final BiConsumer<State, State> changed;
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private final Timeline interval = new Timeline(new KeyFrame(Duration.seconds(6), e -> probe()));
  private State last;
  private boolean checking;
  private boolean closed;

  ConnectionMonitor(LibraryBackend data, BiConsumer<State, State> changed) {
    this.data = data;
    this.changed = changed;
    interval.setCycleCount(Timeline.INDEFINITE);
  }

  void start() {
    probe();
    interval.play();
  }

  void probe() {
    if (checking || closed) return;
    checking = true;
    worker.submit(
        () -> {
          try {
            var state = data.health();
            Platform.runLater(
                () -> {
                  checking = false;
                  if (closed || state.equals(last)) return;
                  var previous = last;
                  last = state;
                  changed.accept(previous, state);
                });
          } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
          }
        });
  }

  @Override
  public void close() {
    closed = true;
    interval.stop();
    worker.shutdownNow();
  }
}
