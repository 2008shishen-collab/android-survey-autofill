(function () {
  var cfg = window.__wjCfg || {};
  var KB = window.__wjKb || [];
  var LETTERS = "ABCDEFGH";
  var out = function (s) { try { WJAuto.log(String(s)); } catch (e) {} };
  var st = function (s) { try { WJAuto.status(String(s)); } catch (e) {} };
  var norm = function (s) {
    return (s || "").replace(/\s+/g, "")
      .replace(/[（）()？?【】\[\]、，,。.:：；;·•*]/g, "");
  };
  var sleep = function (ms) { return new Promise(function (r) { setTimeout(r, ms); }); };
  var rand = function (a, b) { return a + Math.floor(Math.random() * (b - a + 1)); };
  var mmss = function (s) {
    s = Math.max(0, Math.floor(s));
    return Math.floor(s / 60) + ":" + ("0" + (s % 60)).slice(-2);
  };
  var qsa = function (root, sel) {
    try { return [].slice.call((root || document).querySelectorAll(sel)); } catch (e) { return []; }
  };
  var isVisible = function (el) {
    if (!el) return false;
    try {
      var st0 = window.getComputedStyle(el);
      if (st0.display === "none" || st0.visibility === "hidden" || st0.opacity === "0") return false;
      var r = el.getBoundingClientRect();
      return r.width > 0 && r.height > 0;
    } catch (e) { return !!el.offsetParent; }
  };
  // 兼容 React / Vue 受控输入框的赋值
  function setNativeValue(inp, val) {
    try {
      var proto = inp.tagName === "TEXTAREA" ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
      var desc = Object.getOwnPropertyDescriptor(proto, "value");
      if (desc && desc.set) desc.set.call(inp, val);
      else inp.value = val;
    } catch (e) {
      inp.value = val;
    }
    inp.dispatchEvent(new Event("input", { bubbles: true }));
    inp.dispatchEvent(new Event("change", { bubbles: true }));
  }

  // 通用选项点击与状态回读
  function genericRowChecked(row) {
    if (!row) return false;
    var inp = row.tagName === "INPUT" ? row : row.querySelector("input[type=radio],input[type=checkbox]");
    if (inp && inp.checked) return true;
    var aria = row.getAttribute && row.getAttribute("aria-checked");
    if (aria === "true") return true;
    var ariaChild = row.querySelector && row.querySelector("[aria-checked='true']");
    if (ariaChild) return true;
    var cls = (row.className && typeof row.className === "string") ? row.className : "";
    if (/(^|[\s_-])(checked|selected|active|is-checked|ant-radio-wrapper-checked|ant-checkbox-wrapper-checked)([\s_-]|$)/i.test(cls)) {
      return true;
    }
    var inner = row.querySelector && row.querySelector("a,span,div");
    if (inner && typeof inner.className === "string" && /(jqradio|jqcheck|radio|checkbox)/i.test(inner.className)) {
      if (/checked|selected|active/i.test(inner.className)) return true;
    }
    return false;
  }

  function genericSetRow(row, want) {
    if (genericRowChecked(row) === want) return true;
    var targets = [
      row.querySelector && row.querySelector("a"),
      row.querySelector && row.querySelector("input[type=radio],input[type=checkbox]"),
      row.querySelector && row.querySelector(".label,label"),
      row
    ];
    for (var i = 0; i < targets.length; i++) {
      var t = targets[i];
      if (!t) continue;
      try { t.click(); } catch (e) {}
      if (genericRowChecked(row) === want) return true;
    }
    return genericRowChecked(row) === want;
  }

  // 从选项行提取统一字母（优先保留原首字母 A-H，否则按索引分配 A-H）
  function letterForRow(rawText, idx) {
    var m = (rawText || "").trim().match(/^([A-Ha-h])\s*[、.．)）\s]/);
    if (m) return m[1].toUpperCase();
    return LETTERS.charAt(idx) || "";
  }

  function formatOptForLlm(rawText, letter) {
    var t = (rawText || "").trim();
    if (/^[A-Ha-h]\s*[、.．)）\s]/.test(t)) return t;
    return letter + "、" + t;
  }

  function genericFillName(name) {
    if (!name) return false;
    var blocks = qsa(document, "[topic],.question-item,.question-main,.field-container,.ant-form-item,.fbc_item,.form-item,div,section");
    for (var i = 0; i < blocks.length; i++) {
      var el = blocks[i];
      if (!el.textContent || el.textContent.length > 120) continue;
      if (!/(姓名|真实姓名|答题人|您的名字)/.test(el.textContent)) continue;
      var inp = el.querySelector("input[type=text],input:not([type]),textarea");
      if (!inp || !isVisible(inp)) continue;
      inp.focus();
      setNativeValue(inp, name);
      inp.blur();
      return true;
    }
    // 兜底：直接匹配 placeholder / aria-label 含“姓名”的输入框
    var inputs = qsa(document, "input[type=text],input:not([type])");
    for (var j = 0; j < inputs.length; j++) {
      var ip = inputs[j];
      var hint = (ip.getAttribute("placeholder") || "") + " " + (ip.getAttribute("aria-label") || "") + " " + (ip.name || "");
      if (/(姓名|name)/i.test(hint) && isVisible(ip)) {
        ip.focus();
        setNativeValue(ip, name);
        ip.blur();
        return true;
      }
    }
    return false;
  }

  function genericFindSubmit() {
    var all = qsa(document, "button,input[type=submit],a,div,span");
    for (var i = 0; i < all.length; i++) {
      var e = all[i];
      if (!isVisible(e)) continue;
      if (e.tagName === "INPUT" && /^提\s*交/.test((e.value || "").trim())) return e;
      if (e.children.length > 1) continue;
      var tx = (e.textContent || "").trim();
      if (/^(提\s*交(答卷|问卷|试卷|表单)?|交\s*卷|完成并提交)$/.test(tx)) return e;
    }
    return null;
  }

  // ==================== 平台适配器列表（按匹配优先级排列） ====================

  // 1. 问卷星（保持原实测 DOM 契约，零退化）
  var WjxAdapter = {
    id: "wjx",
    name: "问卷星",
    match: function (url) {
      return /(wjx\.cn|wjx\.com|wjx\.top)/i.test(url)
        || qsa(document, "[topic] .topichtml").length > 0;
    },
    questions: function () {
      return qsa(document, "[topic]").filter(function (el) {
        return el.querySelector(".topichtml") && el.querySelectorAll(".ui-radio,.ui-checkbox").length >= 2;
      });
    },
    stemOf: function (blk) {
      var t = blk.querySelector(".topichtml");
      return (t ? t.textContent : "").trim();
    },
    isMulti: function (blk) { return !!blk.querySelector(".ui-checkbox"); },
    rows: function (blk) { return qsa(blk, ".ui-radio,.ui-checkbox"); },
    rowText: function (row) {
      var l = row.querySelector(".label");
      return ((l ? l.textContent : row.textContent) || "").trim();
    },
    rowChecked: function (row) {
      var i = row.querySelector("input");
      if (i && i.checked) return true;
      var a = row.querySelector("a");
      return !!(a && /checked|selected/i.test(a.className || ""));
    },
    setRow: function (row, want) {
      if (this.rowChecked(row) === want) return true;
      var a = row.querySelector("a");
      if (a) a.click();
      if (this.rowChecked(row) === want) return true;
      var i = row.querySelector("input");
      if (i) i.click();
      if (this.rowChecked(row) === want) return true;
      var l = row.querySelector(".label");
      if (l) l.click();
      return this.rowChecked(row) === want;
    },
    fillName: function (name) {
      if (!name) return false;
      var fs = qsa(document, "[topic]").filter(function (el) { return /姓名/.test(el.textContent || ""); });
      for (var i = 0; i < fs.length; i++) {
        var inp = fs[i].querySelector("input[type=text],input:not([type])");
        if (!inp) continue;
        inp.focus();
        setNativeValue(inp, name);
        inp.blur();
        return true;
      }
      return genericFillName(name);
    }
  };

  // 2. 腾讯问卷（wj.qq.com）
  var TxwjAdapter = {
    id: "txwj",
    name: "腾讯问卷",
    match: function (url) {
      return /wj\.qq\.com/i.test(url)
        || qsa(document, ".question-main,.question-item,[data-question-id]").length > 0;
    },
    questions: function () {
      var sels = [".question-item", ".question-main", "[data-question-id]", "[class*='question-wrapper']"];
      for (var i = 0; i < sels.length; i++) {
        var list = qsa(document, sels[i]).filter(function (el) {
          return TxwjAdapter.rows(el).length >= 2;
        });
        if (list.length) return list;
      }
      return [];
    },
    stemOf: function (blk) {
      var t = blk.querySelector(".question-title,.title-text,[class*='question-title'],[class*='title'],h3,h4");
      return (t ? t.textContent : "").trim();
    },
    isMulti: function (blk) {
      if (blk.querySelector("input[type=checkbox],[role=checkbox],[class*='checkbox'],[class*='multi']")) return true;
      return /多选|多项/.test(this.stemOf(blk));
    },
    rows: function (blk) {
      var sels = [".option-item", ".choice-item", "[role=radio]", "[role=checkbox]", "label"];
      for (var i = 0; i < sels.length; i++) {
        var rs = qsa(blk, sels[i]).filter(function (r) { return (r.textContent || "").trim().length > 0; });
        if (rs.length >= 2) return rs;
      }
      return [];
    },
    rowText: function (row) {
      var t = row.querySelector(".option-text,.label-text,p,span");
      return ((t ? t.textContent : row.textContent) || "").trim();
    },
    rowChecked: genericRowChecked,
    setRow: genericSetRow
  };

  // 3. 金数据（jinshuju.net / jinshuju.com）
  var JinshujuAdapter = {
    id: "jinshuju",
    name: "金数据",
    match: function (url) {
      return /jinshuju\.(net|com)/i.test(url)
        || qsa(document, ".published-form__body,.field-container,[data-api-code]").length > 0;
    },
    questions: function () {
      var sels = [".field-container", "[data-api-code]", ".ant-form-item"];
      for (var i = 0; i < sels.length; i++) {
        var list = qsa(document, sels[i]).filter(function (el) {
          return JinshujuAdapter.rows(el).length >= 2;
        });
        if (list.length) return list;
      }
      return [];
    },
    stemOf: function (blk) {
      var t = blk.querySelector(".field-label,.field-title,[class*='field-label'],[class*='title'],label");
      return (t ? t.textContent : "").trim();
    },
    isMulti: function (blk) {
      if (blk.querySelector("input[type=checkbox],.ant-checkbox-wrapper,[role=checkbox]")) return true;
      return /多选|多项/.test(this.stemOf(blk));
    },
    rows: function (blk) {
      var sels = [".choice-wrapper", ".ant-radio-wrapper", ".ant-checkbox-wrapper", "[role=radio]", "[role=checkbox]", "label"];
      for (var i = 0; i < sels.length; i++) {
        var rs = qsa(blk, sels[i]).filter(function (r) { return (r.textContent || "").trim().length > 0; });
        if (rs.length >= 2) return rs;
      }
      return [];
    },
    rowText: function (row) { return (row.textContent || "").trim(); },
    rowChecked: genericRowChecked,
    setRow: genericSetRow
  };

  // 4. 考试星 & 麦客表单（kaoshixing / mikecrm）
  var ExamMikeAdapter = {
    id: "exam_mike",
    name: "考试星/麦客",
    match: function (url) {
      return /(kaoshixing\.com|mikecrm\.com|mike-x\.com)/i.test(url)
        || qsa(document, ".questions-content,.fbc_item,.fb_component").length > 0;
    },
    questions: function () {
      var sels = [".questions-content", ".question-content", ".fbc_item", ".fb_component"];
      for (var i = 0; i < sels.length; i++) {
        var list = qsa(document, sels[i]).filter(function (el) {
          return ExamMikeAdapter.rows(el).length >= 2;
        });
        if (list.length) return list;
      }
      return [];
    },
    stemOf: function (blk) {
      var t = blk.querySelector(".exam-question,.question-title,.fbc_title,.fb_title,[class*='title']");
      return (t ? t.textContent : "").trim();
    },
    isMulti: function (blk) {
      if (blk.querySelector("input[type=checkbox],[class*='checkbox'],[class*='multiple']")) return true;
      return /多选|不定项/.test(this.stemOf(blk));
    },
    rows: function (blk) {
      var sels = [".select.single-select", ".select.multi-select", ".answers .select", ".fbc_option", "label", "li"];
      for (var i = 0; i < sels.length; i++) {
        var rs = qsa(blk, sels[i]).filter(function (r) { return (r.textContent || "").trim().length > 0; });
        if (rs.length >= 2) return rs;
      }
      return [];
    },
    rowText: function (row) { return (row.textContent || "").trim(); },
    rowChecked: genericRowChecked,
    setRow: genericSetRow
  };

  // 5. 通用 H5 表单兜底适配器（原生 radio/checkbox、ARIA、ElementUI/Vant/AntD/WeUI）
  function commonAncestor(nodes) {
    if (!nodes.length) return null;
    var cur = nodes[0].parentElement;
    while (cur && cur !== document.body) {
      var allIn = true;
      for (var i = 1; i < nodes.length; i++) {
        if (!cur.contains(nodes[i])) { allIn = false; break; }
      }
      if (allIn) return cur;
      cur = cur.parentElement;
    }
    return nodes[0].parentElement;
  }

  function optionRowForInput(inp) {
    if (inp.id) {
      var lb = document.querySelector("label[for='" + inp.id.replace(/'/g, "\\'") + "']");
      if (lb && (lb.textContent || "").trim()) return lb.parentElement && lb.parentElement.contains(inp) ? lb.parentElement : lb;
    }
    var p = inp.parentElement;
    for (var depth = 0; depth < 3 && p; depth++) {
      if ((p.textContent || "").trim().length > 0 && p.querySelectorAll("input[type=radio],input[type=checkbox]").length === 1) {
        return p;
      }
      p = p.parentElement;
    }
    return inp.parentElement || inp;
  }

  function extractStemFromBlock(blk, optRows) {
    var titleEl = blk.querySelector("legend,h1,h2,h3,h4,h5,[class*='title'],[class*='question'],[class*='stem'],[class*='label']");
    if (titleEl && optRows.indexOf(titleEl) < 0) {
      var txt = (titleEl.textContent || "").trim();
      if (txt.length >= 2) return txt;
    }
    // 尝试取块内第一个不包含选项的子节点，或前一个兄弟节点
    for (var i = 0; i < blk.children.length; i++) {
      var ch = blk.children[i];
      var hasOpt = false;
      for (var j = 0; j < optRows.length; j++) if (ch === optRows[j] || ch.contains(optRows[j])) { hasOpt = true; break; }
      if (!hasOpt && (ch.textContent || "").trim().length >= 2) return ch.textContent.trim();
    }
    var prev = blk.previousElementSibling;
    if (prev && (prev.textContent || "").trim().length >= 2 && (prev.textContent || "").trim().length < 200) {
      return prev.textContent.trim();
    }
    return (blk.textContent || "").trim().slice(0, 60);
  }

  var GenericAdapter = {
    id: "generic",
    name: "通用H5表单",
    match: function () { return true; },
    questions: function () {
      var outBlks = [];
      var seen = [];
      // 策略 A：按原生 radio/checkbox 的 name 或父容器分组
      var inputs = qsa(document, "input[type=radio],input[type=checkbox]");
      var byName = {};
      var unnamed = [];
      for (var i = 0; i < inputs.length; i++) {
        var inp = inputs[i];
        var nm = inp.getAttribute("name");
        if (nm) {
          var key = inp.type + "::" + nm;
          if (!byName[key]) byName[key] = [];
          byName[key].push(inp);
        } else {
          unnamed.push(inp);
        }
      }
      Object.keys(byName).forEach(function (k) {
        var grp = byName[k];
        if (grp.length < 2) return;
        var rows = grp.map(optionRowForInput);
        var anc = commonAncestor(rows);
        if (!anc || seen.indexOf(anc) >= 0) return;
        seen.push(anc);
        outBlks.push({ el: anc, rows: rows, multi: grp[0].type === "checkbox" });
      });

      // 策略 B：常见 UI 框架 / ARIA 选项组（无原生 input 或未覆盖）
      if (!outBlks.length) {
        var groups = qsa(document, "[role=radiogroup],[role=group],.el-radio-group,.el-checkbox-group,.van-radio-group,.van-checkbox-group,.ant-radio-group,.ant-checkbox-group,.weui-cells_radio,.weui-cells_checkbox");
        for (var g = 0; g < groups.length; g++) {
          var box = groups[g];
          var rs = qsa(box, "[role=radio],[role=checkbox],.el-radio,.el-checkbox,.van-radio,.van-checkbox,.ant-radio-wrapper,.ant-checkbox-wrapper,.weui-check__label")
            .filter(function (r) { return (r.textContent || "").trim().length > 0; });
          if (rs.length < 2) continue;
          var container = box.parentElement && (box.parentElement.textContent || "").length < 800 ? box.parentElement : box;
          var multi = !!(box.querySelector("[role=checkbox],.el-checkbox,.van-checkbox,.ant-checkbox-wrapper,input[type=checkbox]")
            || /checkbox/i.test(box.className || ""));
          outBlks.push({ el: container, rows: rs, multi: multi });
        }
      }
      return outBlks;
    },
    stemOf: function (blk) { return extractStemFromBlock(blk.el, blk.rows); },
    isMulti: function (blk) { return !!blk.multi; },
    rows: function (blk) { return blk.rows; },
    rowText: function (row) { return (row.textContent || "").trim(); },
    rowChecked: genericRowChecked,
    setRow: genericSetRow
  };

  var ADAPTERS = [WjxAdapter, TxwjAdapter, JinshujuAdapter, ExamMikeAdapter, GenericAdapter];

  function pickAdapter() {
    var url = String(window.location.href || "");
    for (var i = 0; i < ADAPTERS.length; i++) {
      var a = ADAPTERS[i];
      try {
        if (a.match(url, document)) {
          var qs = a.questions();
          if (qs && qs.length > 0) return { adapter: a, qs: qs };
        }
      } catch (e) {}
    }
    return null;
  }

  // ==================== 提交、分数读取与解析回收 ====================

  function clickSubmit(adapter) {
    var btn = (adapter && adapter.findSubmit) ? adapter.findSubmit() : genericFindSubmit();
    if (!btn) { out("没找到提交按钮"); return false; }
    out("提交…");
    st("正在提交…");
    btn.click();
    setTimeout(function () {
      var ok = qsa(document, "button,a,div,span").filter(function (e) {
        return e.children.length === 0 && /^(确定|确认)$/.test((e.textContent || "").trim()) && isVisible(e);
      })[0];
      if (ok) ok.click();
      setTimeout(function () { reportScore(); learnFromAnalysis(); }, 2600);
    }, 1500);
    return true;
  }
  window.__wjSubmit = function () { return clickSubmit(null); };

  async function learnFromAnalysis() {
    var t = qsa(document, "button,a,div,span").filter(function (e) {
      return e.children.length === 0 && /查看答题解析|查看解析/.test(e.textContent || "");
    })[0];
    if (!t) return;
    out("打开答题解析，回收正确答案…");
    t.click();
    await sleep(3000);
    var txt = document.body ? (document.body.innerText || "") : "";
    var re = /(\d{1,2})\s*[.、]\s*([^\n]{4,60})[\s\S]{0,600}?正确答案[:：]\s*([A-H]+)/g;
    var pairs = [], m;
    while ((m = re.exec(txt)) !== null) {
      var stem = m[2].replace(/[\s*]/g, "");
      if (stem.length >= 6) pairs.push({ n: +m[1], stem: stem, ans: m[3] });
    }
    if (!pairs.length) { out("解析里未提取到正确答案"); return; }
    try { WJAuto.mergeKb(JSON.stringify(pairs)); } catch (e) { out("写题库异常 " + e); }
    out("回收 " + pairs.length + " 条正确答案");
  }

  function reportScore() {
    var t = document.body ? (document.body.innerText || "") : "";
    var best = "";
    var els = qsa(document, "*").filter(function (e) {
      return e.children.length === 0 && isVisible(e);
    });
    for (var i = 0; i < els.length; i++) {
      var tx = (els[i].textContent || "").trim();
      if (/^\d{1,3}$/.test(tx) && tx !== "100") { best = tx; break; }
    }
    if (!best) { var m = t.match(/(\d{1,3})\s*分(?!\s*钟)/); best = m ? m[1] : ""; }
    var m2 = t.match(/答对\s*(\d+)/);
    var s = (best ? best + " 分" : "未读到") + (m2 ? "，答对 " + m2[1] + " 题" : "");
    out("【分数】" + s);
    st("完成：" + s);
  }

  function askLlm(stem, optsWithLetter, multi) {
    var res = "";
    try { res = WJAuto.ask(JSON.stringify({ q: stem, o: optsWithLetter, m: multi })); } catch (e) { return ""; }
    res = (res || "").toUpperCase().replace(/[^A-H]/g, "");
    if (!res) return "";
    if (!multi && res.length > 1) res = res.charAt(0);
    return res;
  }

  function scrolla(px) {
    try { window.scrollBy(0, px); } catch (e) {}
  }

  async function run(picked) {
    if (!picked || !picked.qs.length) {
      if (/感谢|已提交|总分|得分|提交成功/.test(document.body ? document.body.innerText : "")) {
        out("不是答题页，尝试读取分数"); reportScore();
      } else { out("未识别到题目"); st("未识别到题目"); }
      return;
    }

    var adapter = picked.adapter;
    var qs = picked.qs;
    out("[平台] 命中适配器: " + adapter.name + " (" + adapter.id + ")，题目数=" + qs.length);

    var fast = !!cfg.fast;
    var gap = fast ? [150, 300] : [500, 5000];
    var T0 = Date.now();
    var fromKb = 0, fromLlm = 0, fail = [], bad = [];

    st("识别到 " + qs.length + " 题（" + adapter.name + "），开始作答");

    for (var i = 0; i < qs.length; i++) {
      var blk = qs[i];
      var rawStem = adapter.stemOf(blk);
      var stem = norm(rawStem);
      var multi = adapter.isMulti(blk);
      var rs = adapter.rows(blk);

      // 为每个选项行建立统一字母映射（支持无 A/B/C 前缀的平台）
      var rowLetters = [];
      var llmOpts = [];
      for (var rIdx = 0; rIdx < rs.length; rIdx++) {
        var rTxt = adapter.rowText(rs[rIdx], rIdx);
        var ch = letterForRow(rTxt, rIdx);
        rowLetters.push(ch);
        llmOpts.push(formatOptForLlm(rTxt, ch));
      }

      var rule = null;
      for (var j = 0; j < KB.length; j++) {
        try { if (new RegExp(KB[j].kw).test(stem)) { rule = KB[j]; break; } } catch (e) {}
      }
      var letters = "", src = "";
      if (rule) { letters = String(rule.ans || "").toUpperCase(); src = "题库"; fromKb++; }
      else {
        letters = askLlm(rawStem, llmOpts, multi);
        if (letters) { src = "模型"; fromLlm++; } else { fail.push(stem.slice(0, 18) || ("#" + (i + 1))); }
      }

      if (letters) {
        var dead = [];
        for (var k = 0; k < rs.length; k++) {
          var cLetter = rowLetters[k];
          if (!cLetter) continue;
          if (!adapter.setRow(rs[k], letters.indexOf(cLetter) >= 0)) dead.push(cLetter);
        }
        var actual = "";
        for (var m = 0; m < rs.length; m++) {
          if (adapter.rowChecked(rs[m])) actual += rowLetters[m];
        }
        if (actual !== letters) bad.push("#" + (i + 1) + " 要" + letters + " 实" + actual);
        if (dead.length) bad.push("#" + (i + 1) + " 未生效" + dead.join(""));
        out("#" + (i + 1) + " [" + src + "] " + stem.slice(0, 14) + " => " + letters);
      } else {
        out("#" + (i + 1) + " [没答案] " + stem.slice(0, 18));
      }

      var el = (Date.now() - T0) / 1000;
      st("作答 " + (i + 1) + "/" + qs.length + " · 已用 " + mmss(el));

      if (i < qs.length - 1) {
        await sleep(rand(gap[0], gap[1]));
        if (!fast && Math.random() < 0.08) {
          scrolla(rand(-500, 500));
          await sleep(rand(800, 2000));
        }
      }
    }

    if (cfg.name) {
      var named = adapter.fillName ? adapter.fillName(cfg.name) : genericFillName(cfg.name);
      out("姓名填报: " + (named ? "已填" : "未找到姓名输入框"));
    }

    var summary = "题库 " + fromKb + " · 模型 " + fromLlm + " · 没答案 " + fail.length + " · 不一致 " + bad.length;
    out("统计 " + summary);
    if (fail.length) out("没答案: " + fail.join(" | "));
    if (bad.length) out("不一致: " + bad.join(" | "));

    if (cfg.noSubmit) { out("调试模式：已填不交"); st("已填完，未提交"); return; }
    if (cfg.strict && (fail.length || bad.length)) {
      out("严格模式：存在未确定项，停在提交前"); st("严格模式拦下，见日志"); return;
    }

    var need = (cfg.minMinutes || 5) * 60;
    var used = (Date.now() - T0) / 1000;
    if (used < need) {
      var wait = Math.ceil(need - used);
      out("已填完，距离设定最短时长还剩 " + mmss(wait));
      if (cfg.autoSubmit) {
        while ((Date.now() - T0) / 1000 < need) {
          var left = need - (Date.now() - T0) / 1000;
          st("已填完 · " + mmss(left) + " 后自动提交");
          await sleep(3000);
        }
        clickSubmit(adapter);
      } else {
        st("已填完 · 已用 " + mmss(used) + " · 到底部点提交");
        out("到底部手动点提交即可");
      }
      return;
    }
    if (cfg.autoSubmit) clickSubmit(adapter);
    else { st("已填完 · 已用 " + mmss(used) + " · 到底部点提交"); out("到底部手动点提交"); }
  }

  out("启动 kb=" + KB.length + " strict=" + cfg.strict + " 最短" + (cfg.minMinutes || 5) + "分");
  var tries = 0;
  (function wait() {
    var picked = pickAdapter();
    if (!picked && tries++ < 30) return setTimeout(wait, 500);
    run(picked).catch(function (e) { out("脚本异常 " + e); });
  })();
})();
