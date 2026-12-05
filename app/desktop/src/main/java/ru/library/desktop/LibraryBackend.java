package ru.library.desktop;

import static ru.library.desktop.LibraryData.*;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Data operations required by the desktop presentation. */
interface LibraryBackend {
  ConnectionMonitor.State health() throws InterruptedException;

  Search search(String query, String genre, boolean archived)
      throws IOException, InterruptedException;

  Analytics statistics(int days, boolean includeTitles) throws IOException, InterruptedException;

  Analytics statistics(LocalDate from, LocalDate to, boolean includeTitles)
      throws IOException, InterruptedException;

  default Analytics statistics(DateRangePicker.Range range, boolean includeTitles)
      throws IOException, InterruptedException {
    return statistics(range.from(), range.to(), includeTitles);
  }

  Detail detail(long id) throws IOException, InterruptedException;

  History history(long bookId, String status, long before) throws IOException, InterruptedException;

  History readerHistory(long readerId, String status, long before)
      throws IOException, InterruptedException;

  HistoryPage historyPage(
      long bookId,
      long readerId,
      String status,
      LocalDate from,
      LocalDate to,
      String query,
      int page,
      int size)
      throws IOException, InterruptedException;

  default HistoryPage historyPage(
      long bookId,
      long readerId,
      String status,
      DateRangePicker.Range range,
      String query,
      int page,
      int size)
      throws IOException, InterruptedException {
    return historyPage(
        bookId,
        readerId,
        status,
        range == null ? null : range.from(),
        range == null ? null : range.to(),
        query,
        page,
        size);
  }

  default HistoryPage historyPage(
      long bookId,
      long readerId,
      String status,
      DateRangePicker.Range range,
      String query,
      int page,
      int size,
      List<HistorySort> sorting)
      throws IOException, InterruptedException {
    return historyPage(bookId, readerId, status, range, query, page, size);
  }

  default HistoryPage historyPage(
      long bookId,
      long readerId,
      String status,
      LocalDate from,
      LocalDate to,
      String query,
      int page)
      throws IOException, InterruptedException {
    return historyPage(bookId, readerId, status, from, to, query, page, 50);
  }

  List<ReaderSummary> readers(String query) throws IOException, InterruptedException;

  default List<ReaderSummary> readerDirectory(String query)
      throws IOException, InterruptedException {
    return readers(query);
  }

  Reader reader(long id) throws IOException, InterruptedException;

  Reader registerReader(ReaderRegistration registration) throws IOException, InterruptedException;

  Reader archiveReader(long id) throws IOException, InterruptedException;

  Reader updateReader(long id, ReaderUpdate update) throws IOException, InterruptedException;

  ReaderStatistics readerStatistics(long id, DateRangePicker.Range range)
      throws IOException, InterruptedException;

  Book save(Book previous, Map<String, Object> details) throws IOException, InterruptedException;

  JsonNode archive(Book book) throws IOException, InterruptedException;

  JsonNode register(Book book, String inventory) throws IOException, InterruptedException;

  JsonNode archiveCopy(Copy copy) throws IOException, InterruptedException;

  JsonNode issue(Copy copy, Map<String, String> fields) throws IOException, InterruptedException;

  JsonNode receive(Copy copy) throws IOException, InterruptedException;
}
