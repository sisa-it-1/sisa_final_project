package com.sisa;

import static org.assertj.core.api.Assertions.assertThat;

import com.sisa.support.container.TestcontainersConfiguration;
import java.time.Duration;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class FinalProjectApplicationTests {

  @Autowired private JdbcTemplate jdbcTemplate;

  @Autowired private StringRedisTemplate redisTemplate;

  @Autowired private Flyway flyway;

  @Test
  @DisplayName("Spring Bootアプリケーションが正常に起動する")
  void contextLoads() {}

  @Test
  @DisplayName("MySQLに正常に接続できる")
  void mysqlConnectionTest() {
    Integer result = jdbcTemplate.queryForObject("SELECT 1", Integer.class);

    assertThat(result).isEqualTo(1);
  }

  @Test
  @DisplayName("テスト専用データベースに接続している")
  void testDatabaseIsolationTest() {
    String database = jdbcTemplate.queryForObject("SELECT DATABASE()", String.class);

    assertThat(database).isEqualTo("final_project_test");
  }

  @Test
  @DisplayName("Redisでデータの保存・取得・削除ができる")
  void redisConnectionTest() {
    String key = "test:connection:" + UUID.randomUUID();
    String value = "Hello Redis";

    try {
      redisTemplate.opsForValue().set(key, value);

      assertThat(redisTemplate.opsForValue().get(key)).isEqualTo(value);
    } finally {
      redisTemplate.delete(key);
    }

    assertThat(redisTemplate.hasKey(key)).isFalse();
  }

  @Test
  @DisplayName("RedisでTTLを設定できる")
  void redisTtlTest() {
    String key = "test:ttl:" + UUID.randomUUID();

    try {
      redisTemplate.opsForValue().set(key, "123456", Duration.ofMinutes(5));

      Long ttl = redisTemplate.getExpire(key);

      assertThat(ttl).isNotNull();
      assertThat(ttl).isPositive();
      assertThat(ttl).isLessThanOrEqualTo(300L);
    } finally {
      redisTemplate.delete(key);
    }
  }

  @Test
  @DisplayName("Flywayの未適用マイグレーションが存在しない")
  void flywayMigrationTest() {
    assertThat(flyway.info().pending()).isEmpty();
  }
}
