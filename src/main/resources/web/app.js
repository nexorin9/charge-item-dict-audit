/* 收费项目字典查重系统 · 本机核查工作台
 *
 * 交互层：无 window.DictAuditData 时用确定性演示数据跑通全部交互；
 * Java 工作台可在页面加载前注入 window.DictAuditData，或加载后调用
 * window.DictAuditUI.render(data) / showLoading(n, stage) / showError(err)
 * / showReceipt(receipt) 接真实数据。页面状态同步到 URL query，可分享、可回退。
 */

(function () {
  'use strict';

  /* ---------- 常量 ---------- */

  var SAMPLE_TOTAL = 240;          // 演示数据 >200，用来触发分页
  var PAGE_SIZE = 50;              // 超过 200 行时每页 50
  var PAGINATE_THRESHOLD = 200;
  var BATCH_FADE_MS = 320;         // 与 --dur-4 对齐
  var OVERLAY_MAX_WIDTH = 1200;

  var CATEGORY = ['检查', '检验', '治疗', '护理', '床位', '材料'];
  var TYPES = ['R1', 'R2', 'R3', 'R4', 'R5', 'R6', 'R7', '语义R5', '语义R6'];
  var VERDICTS = ['duplicate', 'contained', 'unrelated', 'unknown'];
  var VERDICT_LABEL = {
    duplicate: '疑似重复', contained: '疑似包含',
    unrelated: '判定无关', unknown: '无法判定'
  };
  var BASIS = '《医疗保障基金使用监督管理条例》第三十八条第（三）项';
  var SOURCE_FILE = 'price_table_sample.xlsx';
  var SORT_KEYS = { risk: 1, code: 1, name: 1, row: 1, type: 1, status: 1 };

  /* ---------- DOM ---------- */

  var el = {};
  [
    'demo-banner', 'table-wrap', 'candidate-body', 'candidate-table', 'loading-body',
    'loading-state', 'loading-stage', 'empty-state', 'error-state', 'error-code',
    'error-title', 'error-desc', 'pager', 'pager-summary', 'page-indicator',
    'prev-page', 'next-page', 'checked-count', 'submit-changes', 'action-hint',
    'rerun-audit', 'retry-load', 'drawer-scrim', 'evidence-drawer', 'close-drawer',
    'workbench', 'batch-switch', 'mode-switch', 'filter-input', 'filter-type',
    'filter-verdict', 'filter-batch', 'sort-select', 'export-csv', 'select-same',
    'clear-selected', 'select-hint', 'fetch-dict', 'empty-rerun', 'receipt-view',
    'back-to-workbench', 'receipt-status', 'receipt-id', 'receipt-time', 'receipt-url',
    'receipt-count', 'receipt-replay', 'receipt-effective', 'receipt-reject',
    'receipt-failed-list', 'excerpt-dialog', 'excerpt-file', 'excerpt-line',
    'excerpt-text', 'close-excerpt', 'states'
  ].forEach(function (id) { el[id] = document.getElementById(id); });
  el.fact = {
    codeName: document.getElementById('fact-code-name'),
    rows: document.getElementById('fact-rows'),
    content: document.getElementById('fact-content'),
    basis: document.getElementById('fact-basis'),
    rule: document.getElementById('fact-rule'),
    status: document.getElementById('fact-status')
  };

  /* ---------- 状态 ---------- */

  var state = {
    findings: [],
    metrics: {},
    batches: [],
    receipts: [],
    demo: true,
    view: 'workbench',
    mode: 'data',
    page: 1,
    q: '',
    type: '',
    verdict: '',
    batch: '',
    sort: 'risk',
    dir: 'desc',
    selectedId: null,
    checked: {},
    excerpts: [],
    urlWritable: true
  };

  /* ---------- 工具 ---------- */

  function pad(value, width) {
    var text = String(value);
    while (text.length < width) { text = '0' + text; }
    return text;
  }

  function isSemantic(type) { return String(type || '').indexOf('语义') === 0; }

  function toVerdict(value) {
    var v = String(value || '').toLowerCase();
    if (v === 'duplicate' || v === '疑似重复' || v === '重复') return 'duplicate';
    if (v === 'contained' || v === '疑似包含' || v === '包含') return 'contained';
    if (v === 'unrelated' || v === '判定无关' || v === '无关') return 'unrelated';
    return 'unknown';
  }

  function normType(value, ruleId) {
    var t = String(value || '');
    if (!t && ruleId) { t = String(ruleId).split('.')[0]; }
    if (/^R[1-7]$/.test(t) || t === '语义R5' || t === '语义R6') return t;
    return 'R7';
  }

  function riskLevelOf(score) {
    if (score >= 80) return '高';
    if (score >= 50) return '中';
    return '低';
  }

  /** 把外部数据规整成工作台内部行结构；字段缺失时给可解释的默认值 */
  function normalizeFinding(raw, index) {
    var f = raw || {};
    var ruleId = f.ruleId || f.rule || '';
    var type = normType(f.type || f.ruleType, ruleId);
    var score = Number(f.riskScore != null ? f.riskScore : f.risk);
    if (!isFinite(score)) { score = 0; }
    var pair = f.pair || {};
    return {
      id: f.id || f.code || ('F-' + pad(index + 1, 5)),
      code: f.code || '',
      name: f.name || '',
      type: type,
      verdict: toVerdict(f.verdict != null ? f.verdict : f.judgement),
      ruleId: ruleId || type,
      ruleVersion: f.ruleVersion || 'v1.0',
      basisRule: f.basisRule || f.basis || '',
      basisSource: f.basisSource || '',
      sourceFile: f.sourceFile || f.file || '',
      sourceRow: Number(f.sourceRow != null ? f.sourceRow : f.row) || 0,
      status: f.status || '启用',
      submitStatus: f.submitStatus || '未提交',
      riskScore: score,
      riskLevel: f.riskLevel || riskLevelOf(score),
      content: f.content || f.connotation || '',
      categoryCode: f.categoryCode || f.category || '',
      excerpt: f.excerpt || '',
      batch: f.batch || '',
      pair: {
        code: pair.code || f.pairCode || '',
        name: pair.name || f.pairName || '',
        sourceFile: pair.sourceFile || f.pairSourceFile || '',
        sourceRow: Number(pair.sourceRow != null ? pair.sourceRow : f.pairSourceRow) || 0,
        excerpt: pair.excerpt || f.pairExcerpt || ''
      }
    };
  }

  /** 确定性演示数据：同一输入两次渲染一致，截图可复现 */
  function buildDemoData() {
    var findings = [];
    for (var i = 1; i <= SAMPLE_TOTAL; i++) {
      var type = TYPES[i % TYPES.length];
      var verdict = i % 13 === 0 ? 'unknown' : (i % 7 === 0 ? 'contained' : 'duplicate');
      var score = (i * 37) % 100;
      var batch = ['2026-11', '2026-10', '2026-09'][i % 3];
      var file = SOURCE_FILE;
      var row = 3 + ((i * 7) % 240);
      findings.push({
        id: 'DEMO-' + pad(i, 4),
        code: 'DEMO-' + pad(i, 4),
        name: '样例项目 ' + pad(i, 3) + ' · ' + CATEGORY[i % CATEGORY.length],
        type: type,
        verdict: verdict,
        ruleId: type + '.' + (1 + (i % 3)),
        ruleVersion: 'v1.' + (2 + (i % 4)),
        basisRule: BASIS,
        basisSource: '医疗保障基金使用监督管理条例',
        sourceFile: file,
        sourceRow: row,
        status: i % 11 === 0 ? '停用' : '启用',
        submitStatus: '未提交',
        riskScore: score,
        riskLevel: riskLevelOf(score),
        content: '项目内涵占位：含常规检查与材料，不含单独计价项。类别码 ' + pad(10 + (i % 30), 2) + '。',
        categoryCode: pad(10 + (i % 30), 2),
        excerpt: '第 ' + row + ' 行原文：样例项目 ' + pad(i, 3) + '，项目编码 DEMO-' + pad(i, 4) + '，价格 ' + (10 + i % 90) + ' 元。',
        batch: batch,
        pair: {
          code: 'DEMO-' + pad(i + 120, 4),
          name: '样例项目 ' + pad(i + 120, 3) + ' · ' + CATEGORY[(i + 1) % CATEGORY.length],
          sourceFile: file,
          sourceRow: row + 1,
          excerpt: '第 ' + (row + 1) + ' 行原文：样例项目 ' + pad(i + 120, 3) + '，与上一条名称/内涵高度相近。'
        }
      });
    }
    return {
      findings: findings,
      metrics: {
        total: 240, duplicate: 93, sameCode: 34, cycles: 2, orphanParent: 5,
        orphan: 7, categoryMismatch: 11, disabled: 21, maxDepth: 6, durationMs: 1840
      },
      batches: [
        { id: '2026-11', name: '2026-11 价表改版' },
        { id: '2026-10', name: '2026-10 价表改版' },
        { id: '2026-09', name: '2026-09 价表改版' }
      ],
      receipts: [{
        id: 'RC-DEMO-0001', status: '待审核', acceptedAt: '2026-11-21 09:30:00',
        auditUrl: 'his://audit/pending/RC-DEMO-0001', failed: []
      }]
    };
  }

  /* ---------- 筛选 / 排序 / 分页 ---------- */

  function filteredFindings() {
    var q = state.q.trim().toLowerCase();
    return state.findings.filter(function (f) {
      if (state.type && f.type !== state.type) return false;
      if (state.verdict && f.verdict !== state.verdict) return false;
      if (state.batch && f.batch !== state.batch) return false;
      if (q && f.code.toLowerCase().indexOf(q) < 0 && f.name.toLowerCase().indexOf(q) < 0) return false;
      return true;
    });
  }

  function parseSort(token, defaultDir) {
    var parts = String(token || '').split('-');
    var key = SORT_KEYS[parts[0]] ? parts[0] : 'risk';
    var dir = parts[1] === 'asc' || parts[1] === 'desc' ? parts[1] : (defaultDir || 'desc');
    return { key: key, dir: dir };
  }

  function sortFindings(rows) {
    var s = parseSort(state.sort + '-' + state.dir, 'desc');
    var sign = s.dir === 'asc' ? 1 : -1;
    return rows.slice().sort(function (a, b) {
      var av, bv;
      if (s.key === 'risk') { av = a.riskScore; bv = b.riskScore; }
      else if (s.key === 'row') { av = a.sourceRow; bv = b.sourceRow; }
      else { av = String(a[s.key] || ''); bv = String(b[s.key] || ''); }
      if (av < bv) return -1 * sign;
      if (av > bv) return 1 * sign;
      return String(a.id).localeCompare(String(b.id));
    });
  }

  function pageSlice(rows) {
    var start = (state.page - 1) * PAGE_SIZE;
    return rows.slice(start, start + PAGE_SIZE);
  }

  /* ---------- URL 同步 ---------- */

  function buildQuery() {
    var pairs = [];
    if (state.q) pairs.push(['q', state.q]);
    if (state.type) pairs.push(['type', state.type]);
    if (state.verdict) pairs.push(['verdict', state.verdict]);
    if (state.batch) pairs.push(['batch', state.batch]);
    if (state.sort !== 'risk' || state.dir !== 'desc') {
      pairs.push(['sort', state.dir === 'asc' ? state.sort + '-asc' : state.sort]);
    }
    if (state.page > 1) pairs.push(['page', state.page]);
    if (state.view === 'receipt') pairs.push(['view', 'receipt']);
    return pairs.map(function (p) {
      return encodeURIComponent(p[0]) + '=' + encodeURIComponent(p[1]);
    }).join('&');
  }

  function syncURL(replace) {
    if (!state.urlWritable) { return; }
    var query = buildQuery();
    var url = location.pathname + (query ? '?' + query : '') + (location.hash || '');
    try {
      if (replace) { history.replaceState(null, '', url); }
      else { history.pushState(null, '', url); }
    } catch (err) {
      // file:// 下 origin 为 null，pushState 会抛 SecurityError；本页交互仍可用，只是地址栏不变
      state.urlWritable = false;
    }
  }

  function readURL() {
    var params = new URLSearchParams(location.search);
    state.q = params.get('q') || '';
    state.type = params.get('type') || '';
    state.verdict = params.get('verdict') || '';
    state.batch = params.get('batch') || '';
    var s = parseSort(params.get('sort') || 'risk', 'desc');
    state.sort = s.key;
    state.dir = s.dir;
    var p = parseInt(params.get('page'), 10);
    state.page = isFinite(p) && p > 0 ? p : 1;
    state.view = params.get('view') === 'receipt' ? 'receipt' : 'workbench';
    // 初始 mode 参数用于真实截图采集：?mode=loading|empty|error 直接落对应状态
    var initialMode = params.get('mode');
    state.initialMode = (initialMode === 'loading' || initialMode === 'empty'
      || initialMode === 'error') ? initialMode : 'data';
  }

  function syncControls() {
    el['filter-input'].value = state.q;
    el['filter-type'].value = state.type;
    el['filter-verdict'].value = state.verdict;
    el['filter-batch'].value = state.batch;
    el['sort-select'].value = state.dir === 'asc' ? state.sort + '-asc' : state.sort;
    if (el['sort-select'].value !== (state.dir === 'asc' ? state.sort + '-asc' : state.sort)) {
      el['sort-select'].value = 'risk';
    }
    Array.prototype.forEach.call(el['batch-switch'].querySelectorAll('.batch-switch__item'), function (btn) {
      btn.classList.toggle('is-current', btn.dataset.batch === state.batch);
    });
    Array.prototype.forEach.call(document.querySelectorAll('[data-sort-ind]'), function (ind) {
      ind.textContent = ind.dataset.sortInd === state.sort ? (state.dir === 'asc' ? '↑' : '↓') : '';
    });
  }

  /* ---------- 渲染 ---------- */

  function cell(text, className, title) {
    var td = document.createElement('td');
    if (className) { td.className = className; }
    td.textContent = text == null ? '' : String(text);
    if (title) { td.title = String(title); }
    return td;
  }

  function chip(text) {
    var span = document.createElement('span');
    span.className = 'chip';
    span.textContent = text;
    return span;
  }

  function renderRows() {
    var rows = sortFindings(filteredFindings());
    var totalPages = Math.max(1, Math.ceil(rows.length / PAGE_SIZE));
    if (state.page > totalPages) { state.page = totalPages; }
    var slice = pageSlice(rows);
    var frag = document.createDocumentFragment();

    slice.forEach(function (row) {
      var tr = document.createElement('tr');
      tr.dataset.id = row.id;
      tr.tabIndex = 0;
      tr.setAttribute('aria-label', row.code + ' ' + row.name + '，按回车展开依据');
      if (state.selectedId === row.id) { tr.className = 'is-selected'; }

      var tdCheck = document.createElement('td');
      tdCheck.className = 'col-check';
      var box = document.createElement('input');
      box.type = 'checkbox';
      box.className = 'cell-check';
      box.setAttribute('aria-label', '勾选 ' + row.code);
      box.checked = Boolean(state.checked[row.id]);
      box.addEventListener('click', function (event) { event.stopPropagation(); });
      box.addEventListener('change', function () {
        if (box.checked) {
          // 语义结论只有在用户亲手点勾选框时才允许勾选
          state.checked[row.id] = true;
        } else {
          delete state.checked[row.id];
        }
        renderChecked();
      });
      tdCheck.appendChild(box);
      tr.appendChild(tdCheck);

      tr.appendChild(cell(row.code, 'col-code', row.code));
      tr.appendChild(cell(row.name, null, row.name));
      tr.appendChild(cell(VERDICT_LABEL[row.verdict] || row.verdict));
      tr.appendChild(cell(row.riskScore.toFixed(1) + ' · ' + row.riskLevel, 'col-num'));

      var tdRule = document.createElement('td');
      tdRule.appendChild(chip(row.ruleId));
      tr.appendChild(tdRule);

      tr.appendChild(cell(row.basisRule, null, row.basisRule));
      tr.appendChild(cell(row.sourceFile, null, row.sourceFile));
      tr.appendChild(cell(row.sourceRow, 'col-num'));

      var tdStatus = document.createElement('td');
      tdStatus.appendChild(chip(row.status));
      tr.appendChild(tdStatus);
      tr.appendChild(cell(row.submitStatus));

      var tdAction = document.createElement('td');
      tdAction.className = 'col-actions';
      var btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'btn--text';
      btn.textContent = '依据';
      btn.setAttribute('aria-label', '查看 ' + row.code + ' 的依据');
      btn.addEventListener('click', function (event) {
        event.stopPropagation();
        selectRow(row.id);
      });
      tdAction.appendChild(btn);
      tr.appendChild(tdAction);

      tr.addEventListener('click', function () { selectRow(row.id); });
      tr.addEventListener('keydown', function (event) {
        if (event.key === 'Enter' || event.key === ' ') {
          event.preventDefault();
          selectRow(row.id);
        }
      });
      frag.appendChild(tr);
    });

    el['candidate-body'].innerHTML = '';
    el['candidate-body'].appendChild(frag);

    el['pager-summary'].textContent = '共 ' + rows.length + ' 条 · 第 ' + state.page + ' / ' + totalPages + ' 页';
    el['page-indicator'].textContent = state.page + ' / ' + totalPages;
    el['prev-page'].disabled = state.page <= 1;
    el['next-page'].disabled = state.page >= totalPages;
    el.pager.hidden = state.mode !== 'data' || rows.length <= PAGINATE_THRESHOLD;
  }

  function renderMetrics() {
    Object.keys(state.metrics).forEach(function (key) {
      var node = document.querySelector('[data-metric="' + key + '"]');
      if (node) {
        node.textContent = state.metrics[key];
        node.classList.remove('fact__value--placeholder');
      }
    });
  }

  function renderChecked() {
    var count = Object.keys(state.checked).length;
    el['checked-count'].textContent = '已勾选 ' + count + ' 条';
    el['submit-changes'].disabled = count === 0;
    el['submit-changes'].title = count === 0
      ? '尚未勾选任何结论，勾选后才能提交'
      : '提交后进入 HIS 待审核';
    el['action-hint'].textContent = count === 0
      ? '提交后进入 HIS 待审核，本工具不直接改字典'
      : '已勾选 ' + count + ' 条 · 提交后进入 HIS 待审核，本工具不直接改字典';
  }

  function renderLoadingSkeleton() {
    var frag = document.createDocumentFragment();
    for (var i = 0; i < 8; i++) {
      var tr = document.createElement('tr');
      for (var c = 0; c < 12; c++) {
        var td = document.createElement('td');
        var bar = document.createElement('div');
        bar.className = 'skeleton ' + ['skeleton--code', 'skeleton--text', 'skeleton--short'][c % 3];
        td.appendChild(bar);
        tr.appendChild(td);
      }
      frag.appendChild(tr);
    }
    el['loading-body'].innerHTML = '';
    el['loading-body'].appendChild(frag);
  }

  function applyMode(mode) {
    state.mode = mode;
    el['candidate-table'].hidden = mode !== 'data';
    el['loading-state'].hidden = mode !== 'loading';
    el['empty-state'].hidden = mode !== 'empty';
    el['error-state'].hidden = mode !== 'error';
    if (mode === 'loading') { renderLoadingSkeleton(); }
    if (mode !== 'data') { el.pager.hidden = true; }
  }

  function renderAll() {
    renderMetrics();
    renderRows();
    renderChecked();
    syncControls();
  }

  /* ---------- 抽屉与原文片段 ---------- */

  function isOverlayMode() { return window.innerWidth <= OVERLAY_MAX_WIDTH; }

  function openDrawer() {
    el['evidence-drawer'].classList.remove('is-collapsed');
    el['drawer-scrim'].hidden = !isOverlayMode();
  }

  function closeDrawer() {
    el['evidence-drawer'].classList.add('is-collapsed');
    el['drawer-scrim'].hidden = true;
  }

  function syncDrawerMode() {
    if (isOverlayMode()) { closeDrawer(); }
    else {
      el['evidence-drawer'].classList.remove('is-collapsed');
      el['drawer-scrim'].hidden = true;
    }
  }

  function setFact(node, text) {
    node.textContent = text || '—';
    node.classList.toggle('fact__value--placeholder', !text);
  }

  function selectRow(id) {
    var row = null;
    for (var i = 0; i < state.findings.length; i++) {
      if (state.findings[i].id === id) { row = state.findings[i]; break; }
    }
    if (!row) { return; }
    state.selectedId = id;
    Array.prototype.forEach.call(el['candidate-body'].querySelectorAll('tr'), function (tr) {
      tr.className = tr.dataset.id === id ? 'is-selected' : '';
    });

    setFact(el.fact.codeName, row.code + ' · ' + row.name);
    setFact(el.fact.content, row.content + (row.categoryCode ? '（类别码 ' + row.categoryCode + '）' : ''));
    setFact(el.fact.basis, row.basisRule + (row.basisSource ? '（' + row.basisSource + '）' : ''));
    setFact(el.fact.rule, row.ruleId + ' · ' + row.ruleVersion);
    setFact(el.fact.status, row.status + ' · ' + row.submitStatus + ' · 风险 ' + row.riskLevel);

    state.excerpts = [
      { file: row.sourceFile, line: row.sourceRow, text: row.excerpt },
      { file: row.pair.sourceFile, line: row.pair.sourceRow, text: row.pair.excerpt }
    ];
    renderFactRows();
    openDrawer();
  }

  function renderFactRows() {
    var box = el.fact.rows;
    box.innerHTML = '';
    box.classList.remove('fact__value--placeholder');
    if (!state.excerpts.length) { setFact(box, ''); return; }
    state.excerpts.forEach(function (item, index) {
      var line = document.createElement('div');
      line.className = 'excerpt-row';
      var label = document.createElement('span');
      label.textContent = item.file || '来源文件缺失';
      var link = document.createElement('button');
      link.type = 'button';
      link.className = 'btn--text';
      link.textContent = '第 ' + (item.line || 0) + ' 行';
      link.setAttribute('aria-label', '查看 ' + item.file + ' 第 ' + item.line + ' 行原文片段');
      link.addEventListener('click', function () { openExcerpt(index); });
      line.appendChild(label);
      line.appendChild(link);
      box.appendChild(line);
    });
    box.dataset.copyText = state.excerpts.map(function (item) {
      return item.file + ' 第 ' + item.line + ' 行：' + (item.text || '');
    }).join('\n');
  }

  function openExcerpt(index) {
    var item = state.excerpts[index];
    if (!item || !el['excerpt-dialog']) { return; }
    el['excerpt-file'].textContent = item.file || '—';
    el['excerpt-line'].textContent = item.line || 0;
    el['excerpt-text'].textContent = item.text || '（数据未提供 excerpt 字段）';
    if (typeof el['excerpt-dialog'].showModal === 'function') {
      el['excerpt-dialog'].showModal();
    } else {
      el['excerpt-dialog'].setAttribute('open', '');
    }
  }

  function closeExcerpt() {
    if (typeof el['excerpt-dialog'].close === 'function') { el['excerpt-dialog'].close(); }
    else { el['excerpt-dialog'].removeAttribute('open'); }
  }

  /* ---------- 复制 / 导出 ---------- */

  function copyText(text) {
    if (!text) { return; }
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(text).then(
        function () { el['action-hint'].textContent = '已复制到剪贴板'; },
        function () { legacyCopy(text); }
      );
      return;
    }
    legacyCopy(text);
  }

  function legacyCopy(text) {
    var area = document.createElement('textarea');
    area.value = text;
    area.setAttribute('readonly', '');
    area.style.position = 'fixed';
    area.style.opacity = '0';
    document.body.appendChild(area);
    area.select();
    var ok = false;
    try { ok = document.execCommand('copy'); } catch (err) { ok = false; }
    document.body.removeChild(area);
    el['action-hint'].textContent = ok ? '已复制到剪贴板' : '复制失败，请手动选中文字复制';
  }

  var CSV_HEADERS = ['收费编码', '项目名称', '判定', '风险', '规则', '依据条款', '来源文件', '原文行号', '状态', '提交状态'];

  function csvEscape(value) {
    var text = value == null ? '' : String(value);
    return '"' + text.replace(/"/g, '""') + '"';
  }

  function exportCSV() {
    var rows = sortFindings(filteredFindings());
    var lines = [CSV_HEADERS.map(csvEscape).join(',')];
    rows.forEach(function (f) {
      lines.push([
        f.code, f.name, VERDICT_LABEL[f.verdict] || f.verdict,
        f.riskScore.toFixed(1) + ' · ' + f.riskLevel, f.ruleId, f.basisRule,
        f.sourceFile, f.sourceRow, f.status, f.submitStatus
      ].map(csvEscape).join(','));
    });
    var blob = new Blob(['\uFEFF' + lines.join('\r\n')], { type: 'text/csv;charset=utf-8' });
    var url = URL.createObjectURL(blob);
    var a = document.createElement('a');
    a.href = url;
    var batch = state.batch || (state.batches[0] && state.batches[0].id) || 'ALL';
    a.download = '体检结论_' + batch + '.csv';
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    window.setTimeout(function () { URL.revokeObjectURL(url); }, 0);
    el['action-hint'].textContent = '已导出 ' + rows.length + ' 条结论（UTF-8 BOM CSV）';
  }

  /* ---------- 勾选 / 提交 / 回执 ---------- */

  function selectSame() {
    var rows = filteredFindings().filter(function (f) {
      return !isSemantic(f.type) && (!state.type || f.type === state.type);
    });
    var added = 0;
    rows.forEach(function (f) {
      if (!state.checked[f.id]) { state.checked[f.id] = true; added++; }
    });
    renderRows();
    renderChecked();
    el['select-hint'].textContent = '已批量勾选 ' + added + ' 条非语义结论；语义结论请逐条人工勾选';
  }

  function clearSelected() {
    state.checked = {};
    renderRows();
    renderChecked();
    el['select-hint'].textContent = '已取消全部勾选；语义结论需逐条人工勾选';
  }

  function showView(view) {
    state.view = view;
    el.workbench.hidden = view !== 'workbench';
    if (el.states) { el.states.hidden = view !== 'workbench'; }
    el['receipt-view'].hidden = view !== 'receipt';
  }

  function buildReceipt() {
    var template = state.receipts[0] || {};
    var ids = Object.keys(state.checked);
    var now = new Date();
    function pad2(n) { return pad(n, 2); }
    return {
      id: template.id || ('RC-' + now.getFullYear() + pad2(now.getMonth() + 1) + pad2(now.getDate()) + '-' + pad(ids.length, 4)),
      status: '待审核',
      acceptedAt: template.acceptedAt || (now.getFullYear() + '-' + pad2(now.getMonth() + 1) + '-' + pad2(now.getDate()) + ' ' + pad2(now.getHours()) + ':' + pad2(now.getMinutes()) + ':' + pad2(now.getSeconds())),
      auditUrl: template.auditUrl || 'his://audit/pending/' + (template.id || 'local'),
      count: ids.length,
      failed: (template.failed || []).slice()
    };
  }

  function renderFailed(list) {
    var box = el['receipt-failed-list'];
    box.innerHTML = '';
    if (!list.length) {
      var li = document.createElement('li');
      li.className = 'receipt-failed__empty';
      li.textContent = '本次提交没有失败条目';
      box.appendChild(li);
      return;
    }
    list.forEach(function (item) {
      var li = document.createElement('li');
      li.className = 'receipt-failed__item';
      var text = document.createElement('span');
      text.textContent = (item.code || item.id || '未知条目') + ' · ' + (item.reason || '写入 HIS 失败');
      var btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'btn--text';
      btn.textContent = '死信入口 · 重放';
      btn.setAttribute('aria-label', '重放失败条目 ' + (item.code || item.id));
      btn.addEventListener('click', function () {
        text.textContent = (item.code || item.id) + ' · 已提交重放，等待 HIS 受理';
        btn.disabled = true;
        btn.textContent = '已重放';
      });
      li.appendChild(text);
      li.appendChild(btn);
      box.appendChild(li);
    });
  }

  function showReceipt(receipt) {
    var r = receipt || buildReceipt();
    state.receipt = r;
    el['receipt-id'].textContent = r.id || '—';
    el['receipt-status'].textContent = r.status || '待审核';
    el['receipt-time'].textContent = r.acceptedAt || '—';
    el['receipt-url'].textContent = r.auditUrl || '—';
    el['receipt-count'].textContent = (r.count != null ? r.count : 0) + ' 条';
    el['receipt-effective'].disabled = r.status !== '待审核' ? false : true;
    renderFailed(r.failed || []);
    el['receipt-reject'].hidden = true;
    showView('receipt');
    syncURL(false);
  }

  /** 非法状态跳转给出明确拒绝文案，不允许把待审核单直接改成生效 */
  function gotoReceiptState(target) {
    var current = state.receipt ? state.receipt.status : '待审核';
    if (target === 'effective' && current === '待审核') {
      el['receipt-reject'].hidden = false;
      el['receipt-reject'].textContent =
        '拒绝跳转：回执 ' + (state.receipt ? state.receipt.id : '') + ' 当前为「待审核」，不能直接标记为「生效」；须经 HIS 审核通过后再流转。';
      return false;
    }
    if (target === 'accepted' || target === 'rejected') {
      el['receipt-reject'].hidden = true;
      state.receipt.status = target === 'accepted' ? '已受理' : '已退回';
      el['receipt-status'].textContent = state.receipt.status;
      el['receipt-effective'].disabled = target !== 'accepted';
      return true;
    }
    el['receipt-reject'].hidden = false;
    el['receipt-reject'].textContent = '拒绝跳转：未知状态「' + target + '」，只允许 待审核 → 已受理 / 已退回。';
    return false;
  }

  function showLoading(n, stage) {
    applyMode('loading');
    el['loading-stage'].textContent = '正在体检 ' + (n || 0) + ' 条' + (stage ? ' · ' + stage : '');
  }

  function showError(err) {
    var e = err || {};
    applyMode('error');
    el['error-code'].textContent = e.code || 'E-READ-000';
    el['error-title'].textContent = e.title || '价表读取失败';
    el['error-desc'].textContent = e.detail || [
      '文件：' + (e.file || '未指定文件'),
      '列：' + (e.column || '未指定列'),
      '原因：' + (e.reason || '数据格式不符合 HIS 导出模板'),
      '错误码：' + (e.code || 'E-READ-000')
    ].join('；') + '。请改用 HIS 导出的标准模板后重试。';
  }

  /* ---------- 数据注入 ---------- */

  function adoptData(data, demo) {
    var d = data || buildDemoData();
    state.findings = (d.findings || []).map(normalizeFinding);
    state.metrics = d.metrics || {};
    state.batches = d.batches || [];
    state.receipts = d.receipts || [];
    state.demo = demo !== false;
    state.checked = {};
    state.selectedId = null;
    state.page = 1;

    // 无论注入数据里 checked 为何值，语义结论一律不自动勾选
    (d.findings || []).forEach(function (raw, i) {
      if (raw && raw.checked && !isSemantic(state.findings[i].type)) {
        state.checked[state.findings[i].id] = true;
      }
    });

    el['demo-banner'].hidden = !state.demo;
    applyMode('data');
    renderAll();
  }

  /** Java 工作台注入真实数据后调用 */
  function renderData(data) { adoptData(data, false); }

  /* ---------- 绑定 ---------- */

  el['prev-page'].addEventListener('click', function () {
    if (state.page > 1) { state.page -= 1; renderRows(); syncURL(false); }
  });
  el['next-page'].addEventListener('click', function () {
    var total = Math.ceil(sortFindings(filteredFindings()).length / PAGE_SIZE);
    if (state.page < total) { state.page += 1; renderRows(); syncURL(false); }
  });

  el['filter-input'].addEventListener('input', function () {
    state.q = el['filter-input'].value;
    state.page = 1;
    renderRows();
    syncURL(true);
  });
  [['filter-type', 'type'], ['filter-verdict', 'verdict'], ['filter-batch', 'batch']].forEach(function (pair) {
    el[pair[0]].addEventListener('change', function () {
      state[pair[1]] = el[pair[0]].value;
      state.page = 1;
      renderRows();
      syncURL(false);
    });
  });
  el['sort-select'].addEventListener('change', function () {
    var s = parseSort(el['sort-select'].value, 'desc');
    state.sort = s.key;
    state.dir = s.dir;
    state.page = 1;
    renderRows();
    syncControls();
    syncURL(false);
  });

  Array.prototype.forEach.call(el['candidate-table'].querySelectorAll('th[data-sort]'), function (th) {
    function activate() {
      var key = th.dataset.sort;
      if (state.sort === key) { state.dir = state.dir === 'asc' ? 'desc' : 'asc'; }
      else { state.sort = key; state.dir = key === 'risk' || key === 'row' ? 'desc' : 'asc'; }
      state.page = 1;
      renderRows();
      syncControls();
      syncURL(false);
    }
    th.addEventListener('click', activate);
    th.addEventListener('keydown', function (event) {
      if (event.key === 'Enter' || event.key === ' ') { event.preventDefault(); activate(); }
    });
  });

  el['submit-changes'].addEventListener('click', function () {
    if (!Object.keys(state.checked).length) { return; }
    showReceipt(buildReceipt());
  });

  el['export-csv'].addEventListener('click', exportCSV);
  el['select-same'].addEventListener('click', selectSame);
  el['clear-selected'].addEventListener('click', clearSelected);

  function rerun() {
    var n = state.findings.length || 0;
    showLoading(n, '读取价表');
    window.setTimeout(function () {
      applyMode('data');
      renderAll();
    }, 600);
  }
  el['rerun-audit'].addEventListener('click', rerun);
  el['empty-rerun'].addEventListener('click', rerun);
  el['fetch-dict'].addEventListener('click', function () {
    el['action-hint'].textContent = '已发送「拉本院字典」请求，等待 HIS 回传价表';
    rerun();
  });
  el['retry-load'].addEventListener('click', function () {
    applyMode('data');
    renderAll();
  });

  el['close-drawer'].addEventListener('click', closeDrawer);
  el['drawer-scrim'].addEventListener('click', closeDrawer);
  window.addEventListener('resize', syncDrawerMode);

  el['batch-switch'].addEventListener('click', function (event) {
    var btn = event.target.closest('.batch-switch__item');
    if (!btn) { return; }
    state.batch = btn.dataset.batch || '';
    state.page = 1;
    syncControls();
    renderRows();
    el.workbench.classList.add('is-switching');
    window.setTimeout(function () { el.workbench.classList.remove('is-switching'); }, BATCH_FADE_MS);
    syncURL(false);
  });

  el['mode-switch'].addEventListener('click', function (event) {
    var btn = event.target.closest('.mode-switch__item');
    if (!btn) { return; }
    Array.prototype.forEach.call(el['mode-switch'].querySelectorAll('.mode-switch__item'), function (item) {
      item.classList.toggle('is-current', item === btn);
    });
    applyMode(btn.dataset.mode);
  });

  Array.prototype.forEach.call(document.querySelectorAll('[data-copy]'), function (button) {
    button.addEventListener('click', function () {
      var target = document.getElementById(button.dataset.copy);
      if (!target) { return; }
      copyText(target.dataset.copyText || target.textContent);
    });
  });

  el['close-excerpt'].addEventListener('click', closeExcerpt);
  el['excerpt-dialog'].addEventListener('click', function (event) {
    if (event.target === el['excerpt-dialog']) { closeExcerpt(); }
  });

  el['back-to-workbench'].addEventListener('click', function () {
    showView('workbench');
    syncURL(false);
  });
  el['receipt-replay'].addEventListener('click', function () {
    el['action-hint'].textContent = '失败条目已重新投递到 HIS 队列';
    el['receipt-reject'].hidden = false;
    el['receipt-reject'].textContent = '重放已受理：失败条目已重新投递，回执状态仍为「待审核」。';
  });
  el['receipt-effective'].addEventListener('click', function () {
    // 禁用态按钮不会被点击；若通过脚本强制调用，也走拒绝分支
    gotoReceiptState('effective');
  });

  window.addEventListener('popstate', function () {
    readURL();
    renderRows();
    syncControls();
    if (state.view === 'receipt') { showReceipt(state.receipt || buildReceipt()); }
    else { showView('workbench'); }
  });

  /* ---------- 启动 ---------- */

  window.DictAuditUI = {
    render: renderData,
    showLoading: showLoading,
    showError: showError,
    showReceipt: showReceipt,
    gotoReceiptState: gotoReceiptState,
    reset: function () { showView('workbench'); },
    getState: function () { return state; }
  };

  readURL();
  var injected = window.DictAuditData;
  adoptData(injected && injected.findings ? injected : buildDemoData(), !(injected && injected.findings));
  syncDrawerMode();
  if (state.initialMode && state.initialMode !== 'data') {
    applyMode(state.initialMode);
    Array.prototype.forEach.call(el['mode-switch'].querySelectorAll('.mode-switch__item'), function (item) {
      item.classList.toggle('is-current', item.dataset.mode === state.initialMode);
    });
  }
  if (state.view === 'receipt') { showReceipt(state.receipt || buildReceipt()); }
})();
