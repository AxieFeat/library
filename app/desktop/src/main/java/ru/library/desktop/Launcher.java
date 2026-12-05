package ru.library.desktop;

import javafx.application.Application;

public class Launcher {
  public static void main(String[] args) {
    for (int i = 0; i < args.length; i++) {
      String[] parts = args[i].split("=", 2);
      String property =
          switch (parts[0]) {
            case "--catalog-url" -> "library.catalog.url";
            case "--circulation-url" -> "library.circulation.url";
            default -> null;
          };
      if (property == null) continue;
      String value = parts.length == 2 ? parts[1] : i + 1 < args.length ? args[++i] : "";
      var uri = java.net.URI.create(value);
      if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
          || uri.getHost() == null
          || uri.getQuery() != null
          || uri.getFragment() != null)
        throw new IllegalArgumentException("Expected HTTP(S) service URL for " + parts[0]);
      System.setProperty(property, value);
    }
    Application.launch(Desk.class, args);
  }
}
