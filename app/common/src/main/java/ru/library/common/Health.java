package ru.library.common;

import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class Health {
  private final JdbcClient db;

  public Health(JdbcClient db) {
    this.db = db;
  }

  @GetMapping("/health")
  public Map<String, String> ready() {
    try {
      db.sql("select 1").query(Integer.class).single();
      return Map.of("status", "UP");
    } catch (DataAccessException ex) {
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "База данных недоступна.");
    }
  }
}
