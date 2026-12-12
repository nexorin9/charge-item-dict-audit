package com.chaosforge.dictaudit.audit;

import com.chaosforge.dictaudit.io.CsvWriter;
import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.SourceRef;
import com.chaosforge.dictaudit.rules.Finding;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 换版差异与体检结论合流（任务 55）。
 *
 * <p>差异分组（新增 / 停用 / 改名 / 改挂 / 重复）逐条关联体检结论，输出「变化 → 结论」对照；
 * 新增条目另出《新增项目体检清单》。改名标「名称变更待同步」，改挂号「层级变更影响统计口径」，
 * 各带旧值与新值，逐条带源行号。
 */
public final class MergeConfluence {

  /** 差异类型。 */
  public enum DiffKind {
    ADDED("新增"), REMOVED("停用"), RENAMED("改名"), REPARENTED("改挂"), DUPLICATED("重复");

    private final String label;
    DiffKind(String label) { this.label = label; }
    public String label() { return label; }
  }

  /** 一条差异分组（轻量记录）。 */
  public static final class DiffGroup {
    private final String id;
    private final DiffKind kind;
    private final String code;
    private final String oldValue;
    private final String newValue;
    private final SourceRef source;

    public DiffGroup(String id, DiffKind kind, String code, String oldValue,
        String newValue, SourceRef source) {
      this.id = id;
      this.kind = kind;
      this.code = code;
      this.oldValue = oldValue == null ? "" : oldValue;
      this.newValue = newValue == null ? "" : newValue;
      this.source = source;
    }

    public String id() { return id; }
    public DiffKind kind() { return kind; }
    public String code() { return code; }
    public String oldValue() { return oldValue; }
    public String newValue() { return newValue; }
    public SourceRef source() { return source; }
  }

  /** 一条「变化 → 结论」对照。 */
  public static final class ChangeView {
    private final DiffGroup diff;
    private final List<Finding> findings;
    private final String hint;

    ChangeView(DiffGroup diff, List<Finding> findings, String hint) {
      this.diff = diff;
      this.findings = Collections.unmodifiableList(new ArrayList<>(findings));
      this.hint = hint;
    }

    public DiffGroup diff() { return diff; }
    public List<Finding> findings() { return findings; }
    public String hint() { return hint; }
  }

  /** 合流结果。 */
  public static final class ConfluenceResult {
    private final List<ChangeView> changes;
    private final List<Finding> addedChecklist;
    private final Map<String, Object> counts;

    ConfluenceResult(List<ChangeView> changes, List<Finding> addedChecklist,
        Map<String, Object> counts) {
      this.changes = Collections.unmodifiableList(new ArrayList<>(changes));
      this.addedChecklist = Collections.unmodifiableList(new ArrayList<>(addedChecklist));
      this.counts = Collections.unmodifiableMap(new LinkedHashMap<>(counts));
    }

    public List<ChangeView> changes() { return changes; }
    public List<Finding> addedChecklist() { return addedChecklist; }
    public Map<String, Object> counts() { return counts; }
  }

  private MergeConfluence() {}

  /**
   * @param diffs 差异分组
   * @param items 本版全量目录（新增项体检需要完整上下文）
   * @param findings 本版体检结论
   * @return 变化→结论对照 + 新增项目体检清单
   */
  public static ConfluenceResult merge(
      List<DiffGroup> diffs, List<ChargeItem> items, List<Finding> findings) {
    Map<String, List<Finding>> byCode = new LinkedHashMap<>();
    for (Finding finding : findings) {
      byCode.computeIfAbsent(finding.code(), key -> new ArrayList<>()).add(finding);
    }
    Set<String> addedCodes = new LinkedHashSet<>();
    for (DiffGroup diff : diffs) {
      if (diff.kind() == DiffKind.ADDED) {
        addedCodes.add(diff.code());
      }
    }

    List<ChangeView> changes = new ArrayList<>();
    for (DiffGroup diff : diffs) {
      List<Finding> associated = byCode.getOrDefault(diff.code(), Collections.emptyList());
      String hint;
      switch (diff.kind()) {
        case ADDED:
          hint = "新增项专项体检（同码 / 挂错 / 类别）";
          break;
        case RENAMED:
          hint = "名称变更待同步：" + diff.oldValue() + " → " + diff.newValue();
          break;
        case REPARENTED:
          hint = "层级变更影响统计口径：" + diff.oldValue() + " → " + diff.newValue();
          break;
        case DUPLICATED:
          hint = "新增重复，核对抗重";
          break;
        case REMOVED:
          hint = "停用项，核对是否仍有下级挂接";
          break;
        default:
          hint = "";
      }
      changes.add(new ChangeView(diff, associated, hint));
    }

    // 新增条目清单：用全量上下文跑出的 R1–R7 结论，按新增 code 过滤。
    List<Finding> checklist = new ArrayList<>();
    for (Finding finding : AuditRunner.run(items).findings()) {
      if (addedCodes.contains(finding.code())) {
        checklist.add(finding);
      }
    }

    Map<String, Object> counts = new LinkedHashMap<>();
    counts.put("差异条数", diffs.size());
    counts.put("对照条数", changes.size());
    counts.put("新增条目数", addedCodes.size());
    counts.put("新增项体检结论数", checklist.size());
    for (DiffKind kind : DiffKind.values()) {
      int count = 0;
      for (DiffGroup diff : diffs) {
        if (diff.kind() == kind) {
          count++;
        }
      }
      counts.put(kind.label(), count);
    }
    return new ConfluenceResult(changes, checklist, counts);
  }

  /** @param reportsDir reports 目录 @param result 合流结果 @throws IOException 写文件失败 */
  public static void writeReports(Path reportsDir, ConfluenceResult result) throws IOException {
    Files.createDirectories(reportsDir);
    List<List<String>> changeRows = new ArrayList<>();
    for (ChangeView view : result.changes()) {
      DiffGroup diff = view.diff();
      Set<String> ruleIds = new LinkedHashSet<>();
      for (Finding finding : view.findings()) {
        ruleIds.add(finding.basis().ruleId());
      }
      List<String> rules = new ArrayList<>(ruleIds);
      Collections.sort(rules);
      changeRows.add(List.of(
          diff.id(), diff.kind().name(), diff.code(), diff.oldValue(), diff.newValue(),
          view.hint(), String.join("/", rules),
          diff.source().sourceFile(), String.valueOf(diff.source().sourceRow())));
    }
    CsvWriter.write(reportsDir.resolve("merge-confluence.csv"),
        List.of("change_id", "kind", "code", "old_value", "new_value", "hint",
            "rule_ids", "source_file", "source_row"), changeRows);

    List<List<String>> addedRows = new ArrayList<>();
    for (Finding finding : result.addedChecklist()) {
      addedRows.add(AuditExport.FINDING_HEADER.stream().map(header -> {
        switch (header) {
          case "code": return finding.code();
          case "name": return finding.name();
          case "verdict": return finding.verdict().code();
          case "basis_rule": return finding.basis().ruleId();
          case "basis_clause": return finding.basis().basisClause();
          case "basis_text": return finding.basis().basisText();
          case "source_file": return finding.source().sourceFile();
          case "source_row": return String.valueOf(finding.source().sourceRow());
          default: return "";
        }
      }).collect(java.util.stream.Collectors.toList()));
    }
    CsvWriter.write(reportsDir.resolve("added-items-checklist.csv"),
        AuditExport.FINDING_HEADER, addedRows);

    StringBuilder md = new StringBuilder();
    md.append("# 本版价表变更与体检对照表\n\n");
    for (Map.Entry<String, Object> entry : result.counts().entrySet()) {
      md.append("- ").append(entry.getKey()).append("：").append(entry.getValue()).append("\n");
    }
    md.append("\n| 变化 | 类型 | 编码 | 旧值 | 新值 | 提示 | 命中规则 | 源行 |\n");
    md.append("|---|---|---|---|---|---|---|---|\n");
    for (List<String> row : changeRows) {
      md.append("| ").append(String.join(" | ", row)).append(" |\n");
    }
    md.append("\n## 新增项目体检清单\n\n");
    md.append("| code | name | verdict | rule | 源行 |\n|---|---|---|---|---|\n");
    for (Finding finding : result.addedChecklist()) {
      md.append("| ").append(finding.code()).append(" | ").append(finding.name())
        .append(" | ").append(finding.verdict().code()).append(" | ")
        .append(finding.basis().ruleId()).append(" | ")
        .append(finding.source().sourceFile()).append(":")
        .append(finding.source().sourceRow()).append(" |\n");
    }
    Files.writeString(reportsDir.resolve("merge-confluence.md"), md.toString(),
        StandardCharsets.UTF_8);
  }
}
