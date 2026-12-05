package ru.library.desktop;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

final class HomeGreeting {
  private static final List<String> GENERAL =
      List.of(
          "Что сегодня на повестке дня?",
          "Рады вас видеть!",
          "Чем займёмся сегодня?",
          "Начнём с хорошей книги?",
          "Всё готово для ваших задач.",
          "Хорошего вам рабочего дня!",
          "Добро пожаловать!",
          "Новые книги, новые возможности.");

  private HomeGreeting() {}

  static String next(LocalTime time, String previous) {
    var phrases = new ArrayList<>(GENERAL);
    int hour = time.getHour();
    if (hour >= 5 && hour < 12)
      phrases.addAll(List.of("Доброе утро!", "Прекрасное утро для новых дел."));
    else if (hour >= 12 && hour < 18) phrases.addAll(List.of("Добрый день!", "Плодотворного дня!"));
    else if (hour >= 18 && hour < 23) phrases.addAll(List.of("Добрый вечер!", "Приятного вечера!"));
    else phrases.addAll(List.of("Доброй ночи!", "Тихой ночи и удачной работы."));
    phrases.remove(previous);
    return phrases.get(ThreadLocalRandom.current().nextInt(phrases.size()));
  }
}
