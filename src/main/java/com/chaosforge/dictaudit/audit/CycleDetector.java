package com.chaosforge.dictaudit.audit;

import com.chaosforge.dictaudit.model.ChargeItem;
import com.chaosforge.dictaudit.model.SourceRef;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 层级成环检测（R2）：迭代式 Tarjan 强连通分量。
 *
 * <p>源产品的 {@code OntologyCycleDetector.containsCycle()} 只给布尔且自注「Sound, but maybe
 * incomplete」；这里改写为返回环路径 + 环上节点 + 每个节点的原文行号。
 *
 * <p>用迭代而非递归实现：2 万条深链的递归 DFS 会爆栈，迭代版在规模集上仍是 O(V+E)。
 * 条目数达到 2 万或出现超大强连通分量时，显式给出含「结果可能不可靠」的告警，
 * 不静默吞掉规模带来的不确定性。
 */
public final class CycleDetector {

  /** 触发显式告警的规模阈值。 */
  public static final int UNRELIABLE_THRESHOLD = 20000;

  /** 一个强连通分量对应的环。 */
  public static final class Cycle {
    private final List<String> path;
    private final List<ChargeItem> nodes;
    private final List<SourceRef> sources;

    Cycle(List<String> path, List<ChargeItem> nodes, List<SourceRef> sources) {
      this.path = Collections.unmodifiableList(new ArrayList<>(path));
      this.nodes = Collections.unmodifiableList(new ArrayList<>(nodes));
      this.sources = Collections.unmodifiableList(new ArrayList<>(sources));
    }

    /** @return 环路径（code 序列，自环长度为 1） */
    public List<String> path() { return path; }

    /** @return 环上节点（强连通分量全部成员，按 Tarjan 发现顺序） */
    public List<ChargeItem> nodes() { return nodes; }

    /** @return 每个节点的原文锚点，与 {@link #nodes()} 对齐 */
    public List<SourceRef> sources() { return sources; }

    /** @return 环路径上每个节点的原文行号 */
    public List<Integer> pathSourceRows() {
      Map<String, SourceRef> byCode = new LinkedHashMap<>();
      for (int i = 0; i < nodes.size(); i++) {
        byCode.putIfAbsent(nodes.get(i).code(), sources.get(i));
      }
      List<Integer> rows = new ArrayList<>();
      for (String code : path) {
        SourceRef ref = byCode.get(code);
        rows.add(ref == null ? 0 : ref.sourceRow());
      }
      return rows;
    }

    /** @return 路径是否首尾相接（自环视为闭合） */
    public boolean isClosed() {
      if (path.isEmpty()) {
        return false;
      }
      if (path.size() == 1) {
        return true; // 自环：单节点路径
      }
      return path.get(0).equals(path.get(path.size() - 1));
    }

    @Override
    public String toString() { return String.join("→", path); }
  }

  /** 一次检测的完整结果。 */
  public static final class Analysis {
    private final List<Cycle> cycles;
    private final List<String> warnings;
    private final int nodeCount;
    private final int edgeCount;

    Analysis(List<Cycle> cycles, List<String> warnings, int nodeCount, int edgeCount) {
      this.cycles = Collections.unmodifiableList(new ArrayList<>(cycles));
      this.warnings = Collections.unmodifiableList(new ArrayList<>(warnings));
      this.nodeCount = nodeCount;
      this.edgeCount = edgeCount;
    }

    public List<Cycle> cycles() { return cycles; }
    public List<String> warnings() { return warnings; }
    public int nodeCount() { return nodeCount; }
    public int edgeCount() { return edgeCount; }
    public boolean hasCycle() { return !cycles.isEmpty(); }

    /** @return 结果是否可靠（无告警时为 true） */
    public boolean reliable() { return warnings.isEmpty(); }

    /** @return 告警拼成的单段文本，无告警时为空串 */
    public String warningText() { return String.join("；", warnings); }
  }

  private CycleDetector() {}

  /** @param items 目录条目 @return 是否存在环（兼容源产品布尔语义） */
  public static boolean containsCycle(List<ChargeItem> items) {
    return analyze(items).hasCycle();
  }

  /**
   * @param items 目录条目
   * @return 环列表 + 告警；同输入两次运行结果一致
   */
  public static Analysis analyze(List<ChargeItem> items) {
    if (items == null || items.isEmpty()) {
      return new Analysis(Collections.emptyList(), Collections.emptyList(), 0, 0);
    }

    // 同一 code 以首次出现的条目为代表；重复 code 由 R1 负责，环检测只关心拓扑结构。
    Map<String, Integer> indexByCode = new LinkedHashMap<>();
    List<ChargeItem> representatives = new ArrayList<>();
    for (ChargeItem item : items) {
      if (item.code() == null || indexByCode.containsKey(item.code())) {
        continue;
      }
      indexByCode.put(item.code(), representatives.size());
      representatives.add(item);
    }
    int n = representatives.size();
    List<List<Integer>> adjacency = new ArrayList<>(n);
    for (int i = 0; i < n; i++) {
      adjacency.add(new ArrayList<>());
    }
    int edgeCount = 0;
    for (int i = 0; i < n; i++) {
      String parent = representatives.get(i).parentCode();
      Integer target = parent == null ? null : indexByCode.get(parent);
      if (target != null) {
        adjacency.get(i).add(target);
        edgeCount++;
      }
    }

    int[] index = new int[n];
    int[] lowlink = new int[n];
    boolean[] onStack = new boolean[n];
    java.util.Arrays.fill(index, -1);
    Deque<Integer> sccStack = new ArrayDeque<>();
    List<Cycle> cycles = new ArrayList<>();
    int counter = 0;

    for (int start = 0; start < n; start++) {
      if (index[start] != -1) {
        continue;
      }
      // 显式 DFS 栈：每个元素为 [节点, 下一个待访问的子节点下标]。
      Deque<int[]> callStack = new ArrayDeque<>();
      callStack.push(new int[] {start, 0});
      while (!callStack.isEmpty()) {
        int[] frame = callStack.peek();
        int v = frame[0];
        if (frame[1] == 0) {
          index[v] = lowlink[v] = counter++;
          sccStack.push(v);
          onStack[v] = true;
        }
        List<Integer> children = adjacency.get(v);
        if (frame[1] < children.size()) {
          int w = children.get(frame[1]++);
          if (index[w] == -1) {
            callStack.push(new int[] {w, 0});
          } else if (onStack[w]) {
            lowlink[v] = Math.min(lowlink[v], index[w]);
          }
          continue;
        }
        callStack.pop();
        if (lowlink[v] == index[v]) {
          List<Integer> component = new ArrayList<>();
          Integer popped;
          do {
            popped = sccStack.pop();
            onStack[popped] = false;
            component.add(popped);
          } while (popped != v);
          if (component.size() > 1 || hasSelfLoop(v, adjacency.get(v))) {
            cycles.add(buildCycle(component, adjacency, representatives));
          }
        }
        if (!callStack.isEmpty()) {
          int parent = callStack.peek()[0];
          lowlink[parent] = Math.min(lowlink[parent], lowlink[v]);
        }
      }
    }

    List<String> warnings = new ArrayList<>();
    if (items.size() >= UNRELIABLE_THRESHOLD || n >= UNRELIABLE_THRESHOLD) {
      warnings.add("条目数达到 " + items.size() + "，超长链场景下结果可能不可靠，请核对环路径后使用");
    }
    for (Cycle cycle : cycles) {
      if (cycle.nodes().size() >= UNRELIABLE_THRESHOLD / 2) {
        warnings.add("强连通分量规模 " + cycle.nodes().size() + "，结果可能不可靠，请拆分目录后复核");
      }
    }
    return new Analysis(cycles, warnings, n, edgeCount);
  }

  /** @return 节点是否存在自环边 */
  private static boolean hasSelfLoop(int node, List<Integer> children) {
    for (int child : children) {
      if (child == node) {
        return true;
      }
    }
    return false;
  }

  /** 从一个强连通分量里抽出一条真实闭合的环路径。 */
  private static Cycle buildCycle(
      List<Integer> component, List<List<Integer>> adjacency, List<ChargeItem> representatives) {
    List<ChargeItem> nodes = new ArrayList<>();
    List<SourceRef> sources = new ArrayList<>();
    Set<Integer> members = new HashSet<>(component);
    for (int node : component) {
      nodes.add(representatives.get(node));
      sources.add(representatives.get(node).source());
    }

    List<String> path = new ArrayList<>();
    if (component.size() == 1) {
      path.add(representatives.get(component.get(0)).code());
      return new Cycle(path, nodes, sources);
    }

    // 找一条分量内的边 u→v，再找 v→u 的路径，拼成闭合环。
    int from = -1;
    int to = -1;
    outer:
    for (int node : component) {
      for (int child : adjacency.get(node)) {
        if (child != node && members.contains(child)) {
          from = node;
          to = child;
          break outer;
        }
      }
    }
    if (from >= 0) {
      List<Integer> tail = shortestPath(to, from, adjacency, members);
      if (!tail.isEmpty()) {
        path.add(representatives.get(from).code());
        path.add(representatives.get(to).code()); // 边 from→to 的终点也在环路径上
        for (int node : tail) {
          path.add(representatives.get(node).code()); // 末节点回到 from，路径闭合
        }
      }
    }
    if (path.isEmpty()) {
      // 理论不可达；仍输出全部成员，显式暴露而非静默返回空环。
      for (int node : component) {
        path.add(representatives.get(node).code());
      }
      path.add(representatives.get(component.get(0)).code());
    }
    return new Cycle(normalizePath(path), nodes, sources);
  }

  /** 把环路径旋转到最小 code 起始，保证不同遍历顺序下输出一致。 */
  private static List<String> normalizePath(List<String> path) {
    if (path.size() < 3) {
      return path;
    }
    List<String> body = path.subList(0, path.size() - 1);
    int min = 0;
    for (int i = 1; i < body.size(); i++) {
      if (body.get(i).compareTo(body.get(min)) < 0) {
        min = i;
      }
    }
    List<String> normalized = new ArrayList<>(path.size());
    for (int i = 0; i < body.size(); i++) {
      normalized.add(body.get((min + i) % body.size()));
    }
    normalized.add(normalized.get(0));
    return normalized;
  }

  /** 分量内从 from 到 target 的最短路径（含 target，不含 from）。 */
  private static List<Integer> shortestPath(
      int from, int target, List<List<Integer>> adjacency, Set<Integer> members) {
    Map<Integer, Integer> previous = new LinkedHashMap<>();
    Set<Integer> visited = new LinkedHashSet<>();
    Deque<Integer> queue = new ArrayDeque<>();
    queue.add(from);
    visited.add(from);
    boolean found = false;
    while (!queue.isEmpty() && !found) {
      int current = queue.poll();
      for (int child : adjacency.get(current)) {
        if (!members.contains(child) || visited.contains(child)) {
          continue;
        }
        visited.add(child);
        previous.put(child, current);
        if (child == target) {
          found = true;
          break;
        }
        queue.add(child);
      }
    }
    List<Integer> result = new ArrayList<>();
    if (!found) {
      return result;
    }
    int node = target;
    while (node != from) {
      result.add(node);
      node = previous.get(node);
    }
    Collections.reverse(result);
    return result;
  }
}
