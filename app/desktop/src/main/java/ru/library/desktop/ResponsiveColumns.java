package ru.library.desktop;

import javafx.geometry.Orientation;
import javafx.scene.Node;
import javafx.scene.layout.Region;

final class ResponsiveColumns extends Region {
  private static final double GAP = 12;
  private final Node first;
  private final Node second;
  private final double ratio;
  private final double breakpoint;

  ResponsiveColumns(Node first, Node second, double firstPercent, double breakpoint) {
    this.first = first;
    this.second = second;
    this.ratio = firstPercent / 100;
    this.breakpoint = breakpoint;
    setMinWidth(0);
    getChildren().addAll(first, second);
  }

  boolean isWide() {
    return getWidth() >= breakpoint;
  }

  @Override
  public Orientation getContentBias() {
    return Orientation.HORIZONTAL;
  }

  @Override
  protected double computePrefWidth(double height) {
    return Math.max(breakpoint, first.prefWidth(-1) + GAP + second.prefWidth(-1));
  }

  @Override
  protected double computePrefHeight(double width) {
    if (width < 0) width = computePrefWidth(-1);
    if (width >= breakpoint) {
      double available = width - GAP;
      return Math.max(
          preferredHeight(first, available * ratio),
          preferredHeight(second, available * (1 - ratio)));
    }
    return preferredHeight(first, width) + GAP + preferredHeight(second, width);
  }

  @Override
  protected void layoutChildren() {
    double width = getWidth();
    if (isWide()) {
      double firstWidth = (width - GAP) * ratio;
      first.resizeRelocate(0, 0, firstWidth, getHeight());
      second.resizeRelocate(firstWidth + GAP, 0, width - GAP - firstWidth, getHeight());
    } else {
      double firstHeight = preferredHeight(first, width);
      first.resizeRelocate(0, 0, width, firstHeight);
      second.resizeRelocate(0, firstHeight + GAP, width, preferredHeight(second, width));
    }
  }

  private static double preferredHeight(Node node, double width) {
    return Math.max(node.minHeight(width), node.prefHeight(width));
  }
}
