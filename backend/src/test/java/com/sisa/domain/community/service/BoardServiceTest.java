package com.sisa.domain.community.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.sisa.domain.organization.entity.Branch;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.repository.BranchRepository;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.support.container.TestcontainersConfiguration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** 同じ会社・店舗の掲示板の作成が同時に呼ばれても、1件だけ作られて例外にならないことを確認する。 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class BoardServiceConcurrencyTest {

  private static final int THREADS = 2;

  @Autowired private BoardService boardService;
  @Autowired private TenantRepository tenantRepository;
  @Autowired private BranchRepository branchRepository;
  @Autowired private JdbcTemplate jdbcTemplate;

  @Test
  void createsOnlyOneTenantBoardForConcurrentRequests() throws Exception {
    Long tenantId =
        tenantRepository.saveAndFlush(Tenant.create("Concurrent " + UUID.randomUUID())).getId();

    try {
      runConcurrently(() -> boardService.ensureTenantBoard(tenantId));

      assertThat(countBoards(tenantId)).isEqualTo(1L);
    } finally {
      deleteTenant(tenantId);
    }
  }

  @Test
  void createsOnlyOneBranchBoardForConcurrentRequests() throws Exception {
    Long tenantId =
        tenantRepository.saveAndFlush(Tenant.create("Concurrent " + UUID.randomUUID())).getId();
    Long branchId = branchRepository.saveAndFlush(Branch.create(tenantId, "新宿店", null)).getId();

    try {
      runConcurrently(() -> boardService.ensureBranchBoard(tenantId, branchId));

      assertThat(countBoards(tenantId)).isEqualTo(1L);
    } finally {
      deleteTenant(tenantId);
    }
  }

  /** すべてのスレッドの準備ができてから同時に始め、すべて例外なく終わることを確かめる */
  private void runConcurrently(Runnable task) throws Exception {
    CountDownLatch ready = new CountDownLatch(THREADS);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<?>> results = new ArrayList<>();

    try (ExecutorService executor = Executors.newFixedThreadPool(THREADS)) {
      for (int i = 0; i < THREADS; i++) {
        results.add(
            executor.submit(
                () -> {
                  ready.countDown();
                  start.await();
                  task.run();
                  return null;
                }));
      }
      assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
      start.countDown();

      for (Future<?> result : results) {
        result.get(30, TimeUnit.SECONDS);
      }
    }
  }

  private Long countBoards(Long tenantId) {
    return jdbcTemplate.queryForObject(
        "SELECT COUNT(*) FROM boards WHERE tenant_id = ?", Long.class, tenantId);
  }

  /** このテストで作ったデータだけを、FK の順番（掲示板 → 店舗 → 会社）で消す */
  private void deleteTenant(Long tenantId) {
    jdbcTemplate.update("DELETE FROM boards WHERE tenant_id = ?", tenantId);
    jdbcTemplate.update("DELETE FROM branches WHERE tenant_id = ?", tenantId);
    jdbcTemplate.update("DELETE FROM tenants WHERE id = ?", tenantId);
  }
}
