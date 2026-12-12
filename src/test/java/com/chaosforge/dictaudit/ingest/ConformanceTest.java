package com.chaosforge.dictaudit.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.chaosforge.dictaudit.errors.ErrorCodes;
import com.chaosforge.dictaudit.ingest.Conformance.Difference;
import com.chaosforge.dictaudit.ingest.support.FakeHttpClient;
import com.chaosforge.dictaudit.ingest.support.FakeJdbc;
import com.chaosforge.dictaudit.ingest.support.SharedFixture;
import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.Status;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 四路取数一致性：同一份样例逐字段相等，差异数必须为 0。 */
class ConformanceTest {

  private static final Path SAMPLES = Path.of("tests/samples");

  @TempDir Path tempDir;

  /** 四路都从共享样例出发，逐字段比对。 */
  @Test
  @DisplayName("四路 adapter 读同一份 12 条样例：逐字段差异数 = 0")
  void fourRoutesAreFieldEqual() throws Exception {
    Map<String, List<ChargeItem>> sources = fourRoutes();
    Map<String, Integer> counts = new LinkedHashMap<>();
    sources.forEach((name, items) -> counts.put(name, items.size()));

    Map<String, List<Difference>> report = Conformance.compareAll(sources);
    System.out.println(Conformance.formatReport(counts, report));

    assertEquals(12, counts.get("HIS_API"));
    assertEquals(12, counts.get("JDBC_VIEW"));
    assertEquals(12, counts.get("FILE_DROP"));
    assertEquals(12, counts.get("OFFICIAL_CATALOG"));
    assertTrue(
        report.values().stream().allMatch(List::isEmpty),
        "四路逐字段差异必须为 0，实际：" + report);
  }

  @Test
  @DisplayName("sourceKind 是路由标识：四路天然不同，显式纳入时只差 sourceKind")
  void sourceKindIsRouteIdentity() throws Exception {
    Map<String, List<ChargeItem>> sources = fourRoutes();
    Map<String, List<Difference>> report =
        Conformance.compareAll(sources, Conformance.ALL_FIELDS);
    assertEquals(6, report.size(), "四路两两组合共 6 组");
    for (List<Difference> differences : report.values()) {
      assertFalse(differences.isEmpty());
      assertTrue(
          differences.stream().allMatch(d -> d.field().startsWith("sourceKind")),
          "四路的业务字段应相等，只有 sourceKind 不同：" + differences);
    }
  }

  @Test
  @DisplayName("比对器能定位字段名与两侧取值")
  void compareDetectsDrift() throws Exception {
    List<ChargeItem> his = hisItems();
    List<ChargeItem> drifted = new ArrayList<>(his);
    ChargeItem first = his.get(0);
    drifted.set(
        0,
        ChargeItem.builder()
            .code(first.code())
            .name("被改坏的名称")
            .rawName(first.rawName())
            .aliases(first.aliases())
            .parentCode(first.parentCode())
            .categoryCode(first.categoryCode())
            .officialCode(first.officialCode())
            .content(first.content())
            .status(first.status())
            .price(first.price())
            .source(first.source())
            .build());
    List<Difference> differences = Conformance.compare(his, drifted);
    assertEquals(1, differences.size());
    assertTrue(differences.get(0).field().contains("name"));
    assertTrue(differences.get(0).left().contains("诊察费"));
    assertTrue(differences.get(0).right().contains("被改坏"));
  }

  @Test
  @DisplayName("边界：未知 status 枚举 → unknown，不中断整批")
  void boundaryUnknownStatus() throws Exception {
    String body =
        SharedFixture.hisResponse(1, 20).replaceFirst("\"status\":\"启用\"", "\"status\":\"待定\"");
    FakeHttpClient client = new FakeHttpClient(request -> FakeHttpClient.Response.ok(body));
    IngestResult result =
        new HisDictApiAdapter("http://localhost:9", "token", "/api/v1/charge-items", 20, 1000, 0, client)
            .read();
    assertEquals(12, result.items().size());
    assertEquals(Status.UNKNOWN, result.items().get(0).status());
    assertTrue(result.warnings().stream().anyMatch(w -> w.contains("unknown")));
  }

  @Test
  @DisplayName("边界：父级不存在 → 孤儿")
  void boundaryOrphanParent() throws Exception {
    List<ChargeItem> items = hisItems();
    HashSet<String> codes = new HashSet<>(items.stream().map(ChargeItem::code).toList());
    List<String> orphans =
        items.stream()
            .filter(item -> item.parentCode() != null && !codes.contains(item.parentCode()))
            .map(ChargeItem::code)
            .toList();
    assertTrue(orphans.contains("050501001"), "普通床位费的父级不在样例中，应判孤儿：" + orphans);
  }

  @Test
  @DisplayName("边界：同名多码 → ambiguous，交人工裁定不自动判定")
  void boundaryAmbiguousSameNameDifferentCode() throws Exception {
    List<ChargeItem> items = hisItems();
    ChargeItem base = items.get(0);
    List<ChargeItem> withAmbiguity = new ArrayList<>(items);
    withAmbiguity.add(
        ChargeItem.builder()
            .code("090901002")
            .name("诊察费")
            .aliases(List.of())
            .status(Status.UNKNOWN)
            .source(base.source())
            .build());
    assertEquals("ambiguous", ambiguityLabel(withAmbiguity));
    assertTrue(ErrorCodes.get("E-AMBIGUOUS").action().contains("标 ambiguous"));
  }

  /** 测试层的歧义判定：同名下出现多个不同编码即 ambiguous。 */
  private static String ambiguityLabel(List<ChargeItem> items) {
    Map<String, HashSet<String>> codesByName = new LinkedHashMap<>();
    for (ChargeItem item : items) {
      codesByName.computeIfAbsent(item.name(), key -> new HashSet<>()).add(item.code());
    }
    return codesByName.values().stream().anyMatch(codes -> codes.size() > 1) ? "ambiguous" : "unique";
  }

  private Map<String, List<ChargeItem>> fourRoutes() throws Exception {
    Map<String, List<ChargeItem>> sources = new LinkedHashMap<>();
    sources.put("HIS_API", hisItems());
    sources.put("JDBC_VIEW", jdbcItems());
    sources.put("FILE_DROP", fileDropItems());
    sources.put("OFFICIAL_CATALOG", officialItems());
    return sources;
  }

  private List<ChargeItem> hisItems() throws Exception {
    String body = SharedFixture.hisResponse(1, 20);
    FakeHttpClient client = new FakeHttpClient(request -> FakeHttpClient.Response.ok(body));
    return new HisDictApiAdapter("http://localhost:9", "token", "/api/v1/charge-items", 20, 1000, 0, client)
        .listItems();
  }

  private List<ChargeItem> jdbcItems() throws Exception {
    return new JdbcDictViewAdapter(
            FakeJdbc.connection(SharedFixture.jdbcColumns(), SharedFixture.jdbcRows()),
            "v_his_charge_item_dict",
            "DB-EXPORT-2024-001")
        .listItems();
  }

  private List<ChargeItem> fileDropItems() throws Exception {
    String name = "shared_catalog_filedrop.xlsx";
    Files.copy(SAMPLES.resolve(name), tempDir.resolve(name), StandardCopyOption.REPLACE_EXISTING);
    return new FileDropAdapter(tempDir).listItems();
  }

  private List<ChargeItem> officialItems() throws Exception {
    return new OfficialCatalogAdapter(SAMPLES.resolve("shared_catalog_official.xlsx")).listItems();
  }
}
