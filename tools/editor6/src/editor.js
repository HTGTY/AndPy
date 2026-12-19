import { EditorState, Transaction } from "@codemirror/state";
import {
  EditorView,
  keymap,
  lineNumbers,
  highlightActiveLine,
  highlightActiveLineGutter,
  drawSelection,
  dropCursor,
  highlightSpecialChars,
  highlightWhitespace
} from "@codemirror/view";
import {
  defaultKeymap,
  history,
  historyKeymap,
  indentWithTab,
  undo,
  redo,
  indentMore,
  indentLess,
  insertTab
} from "@codemirror/commands";
import { python } from "@codemirror/lang-python";
import { bracketMatching, indentUnit, syntaxHighlighting, getIndentUnit } from "@codemirror/language";
import {
  autocompletion,
  closeBrackets,
  closeBracketsKeymap,
  completionKeymap,
  startCompletion,
  acceptCompletion,
  snippetCompletion
} from "@codemirror/autocomplete";
import { oneDarkHighlightStyle } from "@codemirror/theme-one-dark";

(function () {
  "use strict";

  function report(message) {
    try {
      if (window.AndPyHost && window.AndPyHost.error) {
        window.AndPyHost.error(String(message));
      }
    } catch (e) {
      // ignore
    }
  }

  function encode(text) {
    return btoa(unescape(encodeURIComponent(text)));
  }

  function decode(base64) {
    return decodeURIComponent(escape(atob(base64)));
  }

  var view = null;
  var currentFont = 14;

  try {
    // Apply the saved font size before CodeMirror builds its styles.
    try {
      var savedFont = parseFloat(localStorage.getItem("andpy.fontSize"));
      if (savedFont >= 10 && savedFont <= 30) {
        currentFont = savedFont;
      }
    } catch (e) {
      // localStorage may be unavailable; use the default.
    }
    document.documentElement.style.setProperty("--andpy-font-size", currentFont + "px");

    var andpyTheme = EditorView.theme(
      {
        "&": {
          backgroundColor: "#0E1116",
          color: "#E6EDF3",
          height: "100%",
          fontSize: "var(--andpy-font-size, 14px)",
          fontFamily: "Roboto Mono, JetBrains Mono, Droid Sans Mono, monospace"
        },
        ".cm-scroller": {
          fontFamily: "Roboto Mono, JetBrains Mono, Droid Sans Mono, monospace",
          lineHeight: "1.55",
          overflow: "auto"
        },
        ".cm-content": {
          caretColor: "#7AA2F7",
          padding: "8px 0"
        },
        ".cm-cursor, .cm-dropCursor": {
          borderLeftColor: "#7AA2F7"
        },
        "&.cm-focused .cm-selectionBackground, .cm-selectionBackground, .cm-content ::selection": {
          backgroundColor: "#2A3B56 !important"
        },
        ".cm-gutters": {
          backgroundColor: "#0E1116",
          color: "#52606D",
          border: "none",
          borderRight: "1px solid #1B2230"
        },
        ".cm-lineNumbers .cm-gutterElement": {
          padding: "0 8px 0 6px"
        },
        ".cm-activeLine": {
          backgroundColor: "#182233",
          boxShadow: "inset 2px 0 0 #3B5BDB"
        },
        ".cm-highlightSpace": {
          backgroundImage: "radial-gradient(circle at 50% 58%, rgba(214,222,232,0.38) 0.11em, transparent 0.14em)",
          backgroundSize: "1ch 100%",
          backgroundRepeat: "repeat-x",
          backgroundPosition: "0 0"
        },
        ".cm-highlightTab": {
          backgroundImage: "url('data:image/svg+xml,<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"200\" height=\"20\"><path stroke=\"%2352606D\" stroke-width=\"1\" fill=\"none\" d=\"M1 10H196L190 5M190 15L196 10M197 4L197 16\"/></svg>')",
          backgroundSize: "auto 100%",
          backgroundPosition: "right 90%",
          backgroundRepeat: "no-repeat",
          opacity: "0.8"
        },
        ".cm-trailingSpace": {
          backgroundColor: "rgba(247,118,142,0.18)"
        },
        ".cm-activeLineGutter": {
          backgroundColor: "#11161D"
        },
        ".cm-selectionMatch": {
          backgroundColor: "#23334D"
        },
        ".cm-matchingBracket": {
          backgroundColor: "#2E4A6E",
          outline: "1px solid #4A6FA5"
        },
        ".cm-tooltip": {
          backgroundColor: "#161B22",
          border: "1px solid #334155",
          borderRadius: "8px",
          color: "#E6EDF3",
          boxShadow: "0 6px 18px rgba(0,0,0,0.45)",
          overflow: "hidden"
        },
        ".cm-tooltip.cm-tooltip-autocomplete > ul": {
          fontFamily: "Roboto Mono, JetBrains Mono, monospace",
          fontSize: "13px",
          maxHeight: "220px"
        },
        ".cm-tooltip.cm-tooltip-autocomplete > ul > li": {
          padding: "6px 10px",
          lineHeight: "1.4"
        },
        ".cm-tooltip.cm-tooltip-autocomplete > ul > li[aria-selected]": {
          backgroundColor: "#2A3B56",
          color: "#FFFFFF"
        },
        ".cm-completionDetail": {
          color: "#8B98A5",
          fontStyle: "normal",
          marginLeft: "8px",
          fontSize: "11px"
        },
        ".cm-completionLabel": {
          fontFamily: "Roboto Mono, JetBrains Mono, monospace"
        },
        ".cm-tooltip-autocomplete .cm-completionIcon": {
          opacity: "0.7"
        }
      },
      { dark: true }
    );

    // Work around a Chromium/WebView IME quirk on Android: when typing a
    // space after a word that just got syntax-highlighted, restyling the DOM
    // can make the browser put the caret before that word. If a plain
    // insertion at the caret is followed by a selection that moved back to
    // (or before) the insertion point, restore the caret to the end of the
    // inserted text. Only on Android and never right after a touch.
    var isAndroid = /Android/i.test(navigator.userAgent || "");
    var lastPointerTime = 0;
    var lastInsert = null;
    try {
      document.addEventListener("touchstart", function () { lastPointerTime = Date.now(); }, true);
      document.addEventListener("mousedown", function () { lastPointerTime = Date.now(); }, true);
    } catch (e) {
      // ignore
    }

    function fixCaretAfterInsertion(update) {
      if (!isAndroid || !view) return;
      var now = Date.now();
      if (update.docChanged) {
        var before = update.startState.selection.main;
        var sel = update.state.selection.main;
        // Bounding box of every change in this update, in both documents.
        var fromA = Infinity, toA = -1, fromB = Infinity, toB = -1, insLen = 0, count = 0;
        try {
          update.changes.iterChanges(function (a0, a1, b0, b1, inserted) {
            count++;
            if (a0 < fromA) fromA = a0;
            if (a1 > toA) toA = a1;
            if (b0 < fromB) fromB = b0;
            if (b1 > toB) toB = b1;
            insLen += inserted.length;
          });
        } catch (e) {
          return;
        }
        if (count > 0 && insLen > 0 && now - lastPointerTime > 600) {
          // The edit happened at a collapsed caret (or replaced the text right
          // before it, as Chrome Android sometimes reports when restyling).
          var atCaret = before.empty && before.head >= fromA && before.head <= toA;
          // Caret landing at/before the start of the changed text after inserting
          // text is the Android highlight-restyle quirk. Bracket auto-close puts
          // the caret inside the inserted text (> fromB), so it is not affected.
          var suspicious = atCaret && sel.empty && sel.head <= fromB;
          if (suspicious) {
            var docLen = update.state.doc.length;
            var expected = Math.min(toB, docLen);
            if (expected !== sel.head && expected >= fromB) {
              AppLogGuard(
                "caret guard (input) restoring " + expected + " (was " + sel.head +
                ", from=" + fromA + "-" + toA + ", new=" + fromB + "-" + toB + ", ins=" + insLen + ")"
              );
              setTimeout(function () {
                try {
                  if (!view) return;
                  var cur = view.state.selection.main;
                  if (cur.head > fromB) return; // user already moved on
                  view.dispatch({ selection: { anchor: expected }, userEvent: "select.caret-guard" });
                } catch (e) {
                  // ignore
                }
              }, 0);
            }
          }
        }
        // Track plain insertions for the split-transaction (selection-only) case.
        var saved = null;
        try {
          update.changes.iterChanges(function (a0, a1, b0, b1, inserted) {
            if (saved) { saved = null; return; }
            if (a0 === a1 && inserted.length > 0 && before.empty && before.head === a0) {
              saved = { fromB: b0, toB: b1, time: now };
            }
          });
        } catch (e) {
          saved = null;
        }
        lastInsert = saved;
        return;
      }
      if (!lastInsert || now - lastInsert.time > 600) return;
      if (now - lastPointerTime < 600) return;
      // Ignore our own corrections.
      for (var ti = 0; ti < update.transactions.length; ti++) {
        var tr = update.transactions[ti];
        var ue = (tr.annotation(Transaction.userEvent) || "").toString();
        if (ue === "select.caret-guard") return;
        // Explicit selection actions (tap, arrow keys, selection drag) win.
        if (!tr.docChanged && ue.indexOf("select") === 0) {
          lastInsert = null;
          return;
        }
      }
      var sel = update.state.selection.main;
      var movedBack = sel.head <= lastInsert.fromB && (sel.empty || sel.to <= lastInsert.fromB);
      if (!movedBack) return;
      var saved = lastInsert;
      lastInsert = null;
      var target = saved.toB;
      if (update.docChanged) {
        try {
          target = update.changes.mapPos(saved.toB, 1);
        } catch (e) {
          target = saved.toB;
        }
      }
      if (target >= 0 && target <= update.state.doc.length) {
        AppLogGuard("caret guard restored " + target + " (was " + sel.head + ")");
        setTimeout(function () {
          try {
            view.dispatch({ selection: { anchor: target }, userEvent: "select.caret-guard" });
          } catch (e) {
            // ignore
          }
        }, 0);
      }
    }

    function AppLogGuard(message) {
      try {
        if (window.AndPyHost && window.AndPyHost.info) window.AndPyHost.info(message);
      } catch (e) {
        // ignore
      }
    }

    var androidCaretGuard = EditorView.updateListener.of(function (update) {
      try { fixCaretAfterInsertion(update); } catch (e) { AppLogGuard("caret guard error: " + (e && e.stack || e)); }
    });

    // Completion dictionary. It is loaded at runtime from
    // Android/data/canner.andpy/files/config/completions.json via
    // AndPyEditor.setConfigBase64(). The built-in fallback below keeps the
    // editor usable if the config file is missing or broken.
    var defaultSnippets = [
      { label: "def", template: "def ${name}(${params}):\n    ${body}", type: "keyword", detail: "函数定义", boost: 1 },
      { label: "class", template: "class ${ClassName}:\n    ${body}", type: "keyword", detail: "类定义", boost: 1 },
      { label: "if", template: "if ${condition}:\n    ${body}", type: "keyword", detail: "if 语句", boost: 1 },
      { label: "for", template: "for ${item} in ${iterable}:\n    ${body}", type: "keyword", detail: "for 循环", boost: 1 },
      { label: "while", template: "while ${condition}:\n    ${body}", type: "keyword", detail: "while 循环", boost: 1 },
      { label: "print", template: "print(${value})", type: "function", detail: "打印输出", boost: 3 },
      { label: "input", template: "input(${prompt})", type: "function", detail: "读取输入", boost: 3 }
    ];
    var defaultModules = {
      os: "操作系统接口", sys: "解释器与系统相关", math: "数学函数", json: "JSON 编解码",
      time: "时间与计时", datetime: "日期与时间", random: "随机数", re: "正则表达式",
      requests: "HTTP 请求库（第三方）", numpy: "数值计算库 numpy", pandas: "数据分析库 pandas"
    };
    var defaultMembers = {
      os: { getcwd: "当前工作目录", listdir: "列出目录内容", mkdir: "创建目录", walk: "遍历目录树", getenv: "读取环境变量" },
      requests: { get: "GET 请求", post: "POST 请求", put: "PUT 请求", delete: "DELETE 请求", Session: "会话类" },
      numpy: { array: "创建数组", arange: "等差数组", zeros: "全 0 数组", ones: "全 1 数组", mean: "均值" },
      pandas: { DataFrame: "二维数据表", Series: "一维序列", read_csv: "读 CSV", concat: "拼接" }
    };

    var dictionary = {
      modules: defaultModules,
      words: [],
      members: defaultMembers,
      snippets: defaultSnippets
    };
    var builtSnippets = [];
    var aliasMap = {
      np: "numpy",
      pd: "pandas",
      plt: "matplotlib.pyplot",
      sns: "seaborn",
      px: "plotly.express",
      go: "plotly.graph_objects",
      cv2: "cv2",
      bs4: "bs4"
    };

    function guessCompletionType(name, detail) {
      if (/(类|class|对象|类型)$/i.test(detail || "")) return "class";
      if (/^[A-Z]/.test(name)) return "class";
      if (/模块/i.test(detail || "")) return "namespace";
      if (/(常量|级别|键)/.test(detail || "")) return "constant";
      if (/^K_/.test(name)) return "constant";
      return "function";
    }

    function buildDictionary(cfg) {
      if (!cfg || typeof cfg !== "object") return dictionary;
      var modules = cfg.modules && typeof cfg.modules === "object" ? cfg.modules : defaultModules;
      var members = cfg.members && typeof cfg.members === "object" ? cfg.members : defaultMembers;
      var words = Array.isArray(cfg.words) ? cfg.words : [];
      var snippets = Array.isArray(cfg.snippets) ? cfg.snippets : defaultSnippets;
      var built = [];
      for (var i = 0; i < snippets.length; i++) {
        var sp = snippets[i];
        if (!sp || !sp.label || !sp.template) continue;
        try {
          built.push(snippetCompletion(sp.template, {
            label: sp.label,
            type: sp.type || "keyword",
            detail: sp.detail || "",
            boost: typeof sp.boost === "number" ? sp.boost : 0
          }));
        } catch (e) {
          // skip malformed snippet
        }
      }
      builtSnippets = built;
      return { modules: modules, words: words, members: members, snippets: snippets };
    }

    function parseAliases(docText) {
      var aliases = {};
      var re = /(?:^|\n)[ \t]*import[ \t]+([A-Za-z_][\w.]*)(?:[ \t]+as[ \t]+([A-Za-z_]\w*))?/g;
      var m;
      while ((m = re.exec(docText))) {
        aliases[m[2] || m[1].split(".")[0]] = m[1];
      }
      var re2 = /(?:^|\n)[ \t]*from[ \t]+([A-Za-z_][\w.]*)[ \t]+import[ \t]+([A-Za-z_]\w*)(?:[ \t]+as[ \t]+([A-Za-z_]\w*))?/g;
      while ((m = re2.exec(docText))) {
        // e.g. "from PIL import Image": Image.Image? We don't know members by class,
        // but use module as base only when the name matches nothing.
        if (m[3]) aliases[m[3]] = m[1];
      }
      return aliases;
    }

    function memberOptionsFor(base, prefix, docText) {
      var resolved = aliasMap[base] || base;
      if (!dictionary.members[resolved]) {
        var parsed = parseAliases(docText);
        if (parsed[base]) resolved = parsed[base];
      }
      var memberMap = dictionary.members[resolved];
      if (!memberMap) {
        // Common case: a class imported directly, e.g. "from requests import Session"
        // or "Session()". Fall back to matching unique member maps by suffix.
        var candidates = [];
        var keys = Object.keys(dictionary.members);
        for (var k = 0; k < keys.length; k++) {
          var last = keys[k].split(".").pop();
          if (last === base) {
            memberMap = dictionary.members[keys[k]];
            break;
          }
        }
      }
      if (!memberMap) return null;
      var lower = (prefix || "").toLowerCase();
      var opts = [];
      for (var name in memberMap) {
        if (!Object.prototype.hasOwnProperty.call(memberMap, name)) continue;
        if (lower && name.toLowerCase().indexOf(lower) !== 0) continue;
        var detail = memberMap[name];
        opts.push({
          label: name,
          type: guessCompletionType(name, detail),
          detail: detail,
          boost: 2
        });
      }
      return opts;
    }

    // Complete names visible in the current file, keywords/modules, and snippets.
    function andpyPythonCompletions(context) {
      var docText = context.state.doc.toString();
      var before = context.state.sliceDoc(Math.max(0, context.pos - 160), context.pos);

      // Member completion: e.g. "requests.ge", "np.ar", "os.path.jo"
      var mm = /([A-Za-z_][A-Za-z0-9_]*)\.([A-Za-z_][A-Za-z0-9_]*)?$/.exec(before);
      if (mm) {
        var base = mm[1];
        var memberPrefix = mm[2] || "";
        var memberOpts = memberOptionsFor(base, memberPrefix, docText);
        if (memberOpts && memberOpts.length) {
          return {
            from: context.pos - memberPrefix.length,
            options: memberOpts,
            validFor: /^[A-Za-z_][A-Za-z0-9_]*$/
          };
        }
        if (!context.explicit) return null;
      }

      var word = context.matchBefore(/[A-Za-z_][A-Za-z0-9_]*/);
      if (!word && !context.explicit) return null;
      var from = word ? word.from : context.pos;
      var prefix = word ? word.text.toLowerCase() : "";

      var candidates = [];
      var seen = Object.create(null);
      function add(list, filterByPrefix) {
        if (!list) return;
        for (var i = 0; i < list.length; i++) {
          var item = list[i];
          if (!item || !item.label || seen[item.label]) continue;
          seen[item.label] = true;
          if (filterByPrefix !== false && prefix && item.label.toLowerCase().indexOf(prefix) !== 0) continue;
          candidates.push(item);
        }
      }

      // 1. Snippets (from config).
      add(builtSnippets);
      // 2. Our module / word dictionary (from config).
      var modList = [];
      for (var modName in dictionary.modules) {
        if (!Object.prototype.hasOwnProperty.call(dictionary.modules, modName)) continue;
        modList.push({ label: modName, type: "namespace", detail: dictionary.modules[modName], boost: 1 });
      }
      add(modList);
      add(dictionary.words);
      // 3. Python built-in globals/keywords (from @codemirror/lang-python).
      try {
        var data = context.state.languageDataAt("autocomplete", context.pos);
        for (var d = 0; d < data.length; d++) {
          var res = data[d](context);
          if (res && res.options) add(res.options);
        }
      } catch (e) {
        // ignore, fall back to custom lists
      }
      // 4. Names that already appear in the file (variables, defs, classes, imports).
      var re = /\b[A-Za-z_][A-Za-z0-9_]*\b/g;
      var m;
      var local = [];
      var localSeen = Object.create(null);
      while ((m = re.exec(docText))) {
        var name = m[0];
        if (localSeen[name]) continue;
        localSeen[name] = true;
        if (name === "def" || name === "class" || name === "if" || name === "for" || name === "while") continue;
        // Never suggest the very token the user is currently typing.
        if (word && name === word.text) continue;
        local.push({ label: name, type: "variable", detail: "文件中", boost: -1 });
      }
      // Put locals after dictionary but avoid giant explicit lists.
      if (local.length > 0) add(local);
      if (candidates.length > 400) candidates = candidates.slice(0, 400);
      if (!candidates.length) return null;
      return { from: from, options: candidates, validFor: /^[A-Za-z_][A-Za-z0-9_]*$/ };
    }

    dictionary = buildDictionary(dictionary);

    var andpyAutocomplete = autocompletion({
      activateOnTyping: true,
      activateOnTypingDelay: 150,
      maxRenderedOptions: 20,
      defaultKeymap: false,
      override: [andpyPythonCompletions],
      icons: true
    });

    // Faint indentation guides (left-side vertical lines at each 4-space level)
    // and stronger current-line highlight.
    var INDENT_CHARS = 4;
    function leadingSpaces(text) {
      var n = 0;
      for (var c = 0; c < text.length; c++) {
        if (text[c] === " ") n++;
        else if (text[c] === "\t") n += INDENT_CHARS;
        else break;
      }
      return n;
    }
    function updateIndentGuides() {
      if (!view) return;
      var content = view.contentDOM;
      if (!content) return;
      var lines = content.querySelectorAll(".cm-line");
      var infos = [];
      for (var i = 0; i < lines.length; i++) {
        var text = lines[i].textContent || "";
        infos.push({ el: lines[i], text: text, leading: leadingSpaces(text), blank: text.trim().length === 0 });
      }
      // A blank line inside an indented block belongs to the indentation of the
      // following non-blank line (or the preceding one at EOF), so the guide
      // continues through empty lines without a gap.
      for (var b = 0; b < infos.length; b++) {
        if (!infos[b].blank) continue;
        var next = b + 1;
        while (next < infos.length && infos[next].blank) next++;
        if (next < infos.length && infos[next].leading >= INDENT_CHARS) {
          infos[b].leading = infos[next].leading;
        } else {
          var prev = b - 1;
          while (prev >= 0 && infos[prev].blank) prev--;
          if (prev >= 0 && infos[prev].leading >= INDENT_CHARS && b === infos.length - 1) {
            infos[b].leading = infos[prev].leading;
          }
        }
      }
      for (var k = 0; k < infos.length; k++) {
        var info = infos[k];
        var lineEl = info.el;
        var stops = [];
        for (var level = INDENT_CHARS; level <= info.leading; level += INDENT_CHARS) {
          stops.push("transparent " + (level - 0.06) + "ch");
          stops.push("rgba(124,156,255,0.30) " + (level - 0.06) + "ch");
          stops.push("rgba(124,156,255,0.30) " + (level + 0.02) + "ch");
          stops.push("transparent " + (level + 0.02) + "ch");
        }
        if (stops.length) {
          lineEl.style.backgroundImage =
            "linear-gradient(to right, " + stops.join(", ") + "), none";
          lineEl.style.backgroundImage =
            "linear-gradient(to right, " + stops.join(", ") + ")";
          lineEl.style.backgroundRepeat = "no-repeat";
          lineEl.style.backgroundPosition = "0 0";
          lineEl.style.backgroundSize = "100% 100%";
        } else {
          lineEl.style.backgroundImage = "";
          lineEl.style.backgroundSize = "";
        }
        var trailing = /\s+$/.test(info.text) && !info.blank;
        lineEl.classList.toggle("andpy-trailing-space", trailing);
      }
    }

    var andpyGuidePlugin = EditorView.updateListener.of(function (update) {
      if (update.docChanged || update.viewportChanged || update.selectionSet) {
        updateIndentGuides();
      }
    });

    var showSpaces = true;
    function applyShowSpaces() {
      try {
        document.documentElement.classList.toggle("andpy-hide-spaces", !showSpaces);
      } catch (e) {
        // ignore
      }
    }
    var spaceStyle = document.createElement("style");
    spaceStyle.textContent =
      "html.andpy-hide-spaces .cm-highlightSpace { background-image: none !important; }" +
      "html.andpy-hide-spaces .cm-highlightTab { background-image: none !important; opacity: 0; }";
    document.head.appendChild(spaceStyle);
    applyShowSpaces();

    var extensions = [
      lineNumbers(),
      highlightActiveLineGutter(),
      highlightActiveLine(),
      highlightSpecialChars(),
      highlightWhitespace(),
      history(),
      drawSelection(),
      dropCursor(),
      EditorState.tabSize.of(4),
      indentUnit.of("    "),
      EditorView.lineWrapping,
      bracketMatching(),
      closeBrackets(),
      python(),
      andpyAutocomplete,
      andpyGuidePlugin,
      syntaxHighlighting(oneDarkHighlightStyle),
      EditorView.contentAttributes.of({
        autocorrect: "off",
        autocapitalize: "off",
        autocomplete: "off",
        spellcheck: "false"
      }),
      keymap.of([
        ...closeBracketsKeymap,
        { key: "Enter", run: acceptCompletion },
        ...completionKeymap,
        ...defaultKeymap,
        ...historyKeymap,
        { key: "Tab", run: function (v) { return acceptCompletion(v) || insertTab(v); }, shift: indentLess }
      ]),
      androidCaretGuard,
      andpyTheme
    ];

    view = new EditorView({
      state: EditorState.create({ extensions: extensions }),
      parent: document.getElementById("editor")
    });

    var app = document.getElementById("app");

    function applyFont(size, persist) {
      currentFont = Math.max(10, Math.min(30, size));
      document.documentElement.style.setProperty("--andpy-font-size", currentFont + "px");
      if (persist) {
        try {
          localStorage.setItem("andpy.fontSize", String(currentFont));
        } catch (e) {
          // ignore
        }
      }
      try {
        view.requestMeasure();
      } catch (e) {
        // ignore
      }
    }

    function fitToWindow() {
      var h = Math.max(window.innerHeight || 0, 1);
      document.documentElement.style.height = h + "px";
      document.body.style.height = h + "px";
      if (app) {
        app.style.height = h + "px";
      }
      try {
        view.requestMeasure();
      } catch (e) {
        // ignore
      }
    }

    var fitScheduled = false;
    function scheduleFit() {
      if (fitScheduled) return;
      fitScheduled = true;
      requestAnimationFrame(function () {
        fitScheduled = false;
        fitToWindow();
      });
    }

    window.addEventListener("resize", scheduleFit);
    window.addEventListener("orientationchange", function () {
      setTimeout(fitToWindow, 100);
    });

    // Pinch-to-zoom for the editor font, instead of zooming the whole WebView.
    var pinchStartDistance = 0;
    var pinchStartFont = currentFont;

    function touchDistance(touches) {
      var dx = touches[0].clientX - touches[1].clientX;
      var dy = touches[0].clientY - touches[1].clientY;
      return Math.sqrt(dx * dx + dy * dy);
    }

    if (app) {
      app.addEventListener(
        "touchstart",
        function (e) {
          if (e.touches.length === 2) {
            pinchStartDistance = touchDistance(e.touches);
            pinchStartFont = currentFont;
            e.preventDefault();
          }
        },
        { passive: false, capture: true }
      );
      app.addEventListener(
        "touchmove",
        function (e) {
          if (e.touches.length === 2 && pinchStartDistance > 0) {
            var d = touchDistance(e.touches);
            if (d > 0) {
              applyFont(pinchStartFont * d / pinchStartDistance, true);
            }
            e.preventDefault();
          }
        },
        { passive: false, capture: true }
      );
      app.addEventListener(
        "touchend",
        function (e) {
          if (e.touches.length < 2) pinchStartDistance = 0;
        },
        { capture: true }
      );
      app.addEventListener(
        "touchcancel",
        function () {
          pinchStartDistance = 0;
        },
        { capture: true }
      );
    }

    // Quick symbol bar. Touch handling is custom so tapping a symbol keeps the
    // editor's IME focus, while a horizontal drag still scrolls the bar.
    function setupSymbolBar() {
      var bar = document.getElementById("symbols");
      if (!bar) return;

      var items = [
        { kind: "command", value: "undo", label: "↶", title: "撤销" },
        { kind: "command", value: "redo", label: "↷", title: "重做" },
        { kind: "command", value: "insertTab", label: "Tab", title: "插入 Tab" },
        { kind: "command", value: "indentMore", label: "⇥", title: "缩进" },
        { kind: "insert", value: "(", label: "(" },
        { kind: "insert", value: ")", label: ")" },
        { kind: "insert", value: "[", label: "[" },
        { kind: "insert", value: "]", label: "]" },
        { kind: "insert", value: "{", label: "{" },
        { kind: "insert", value: "}", label: "}" },
        { kind: "insert", value: "\"", label: "\"" },
        { kind: "insert", value: "'", label: "'" },
        { kind: "insert", value: "=", label: "=" },
        { kind: "insert", value: "#", label: "#" },
        { kind: "insert", value: "+", label: "+" },
        { kind: "insert", value: "-", label: "-" },
        { kind: "insert", value: "*", label: "*" },
        { kind: "insert", value: "/", label: "/" },
        { kind: "insert", value: "&", label: "&" },
        { kind: "insert", value: "<", label: "<" },
        { kind: "insert", value: ">", label: ">" }
      ];

      var commands = {
        undo: undo,
        redo: redo,
        insertTab: function (v) {
          // When the completion popup is open, the Tab button accepts the first item.
          if (acceptCompletion(v)) return;
          insertTab(v);
        },
        indentMore: indentMore
      };

      items.forEach(function (item) {
        var button = document.createElement("button");
        button.type = "button";
        button.tabIndex = -1;
        button.textContent = item.label;
        button.dataset.kind = item.kind;
        button.dataset.value = item.value;
        if (item.title) button.title = item.title;
        bar.appendChild(button);
      });

      function runButton(button) {
        if (!button) return;
        var kind = button.dataset.kind;
        var value = button.dataset.value;
        if (kind === "insert") {
          view.dispatch(view.state.replaceSelection(value || ""));
        } else if (kind === "command") {
          var cmd = commands[value];
          if (cmd) cmd(view);
        } else if (kind === "font") {
          applyFont(currentFont + Number(value || "0"), true);
        }
        try {
          view.focus();
        } catch (e) {
          // ignore
        }
      }

      if (bar.addEventListener) {
        bar.addEventListener("mousedown", function (e) {
          var button = e.target && e.target.closest ? e.target.closest("button[data-kind]") : null;
          if (button) {
            e.preventDefault();
            runButton(button);
          }
        });

        var touch = null;
        bar.addEventListener(
          "touchstart",
          function (e) {
            if (e.touches.length !== 1) return;
            var button = e.target && e.target.closest ? e.target.closest("button[data-kind]") : null;
            touch = {
              startX: e.touches[0].clientX,
              startScroll: bar.scrollLeft,
              button: button,
              moved: false
            };
            e.preventDefault();
          },
          { passive: false }
        );
        bar.addEventListener(
          "touchmove",
          function (e) {
            if (!touch || e.touches.length !== 1) return;
            var dx = e.touches[0].clientX - touch.startX;
            if (Math.abs(dx) > 6) touch.moved = true;
            if (touch.moved) bar.scrollLeft = touch.startScroll - dx;
            e.preventDefault();
          },
          { passive: false }
        );
        bar.addEventListener(
          "touchend",
          function (e) {
            if (touch) {
              if (!touch.moved && touch.button) runButton(touch.button);
              touch = null;
              e.preventDefault();
            }
          },
          { passive: false }
        );
        bar.addEventListener("touchcancel", function () {
          touch = null;
        });
      }
    }

    setupSymbolBar();
    fitToWindow();
    setTimeout(updateIndentGuides, 0);

    window.AndPyEditor = {
      setTextBase64: function (base64) {
        // A fresh state also resets the undo history, so undo cannot jump back
        // into the previously opened file's content.
        view.setState(
          EditorState.create({
            doc: decode(base64),
            extensions: extensions
          })
        );
        fitToWindow();
      },
      getTextBase64: function () {
        return encode(view.state.doc.toString());
      },
      focus: function () {
        view.focus();
      },
      setConfigBase64: function (base64) {
        try {
          var cfg = JSON.parse(decode(base64));
          dictionary = buildDictionary(cfg);
          AppLogGuard("dictionary loaded: modules=" + Object.keys(dictionary.modules).length +
            ", memberGroups=" + Object.keys(dictionary.members).length +
            ", snippets=" + builtSnippets.length +
            ", words=" + dictionary.words.length);
        } catch (e) {
          AppLogGuard("config load failed: " + (e && e.message || e));
        }
      },
      setShowSpaces: function (value) {
        showSpaces = !!value;
        applyShowSpaces();
        AppLogGuard("show_spaces=" + showSpaces);
      }
    };

    window.__andpyView = view;

    if (window.AndPyHost && window.AndPyHost.ready) {
      window.AndPyHost.ready();
    }

    try {
      view.focus();
    } catch (e) {
      // Ignore focus failures; tapping the editor still works.
    }

    setTimeout(fitToWindow, 100);
    setTimeout(function () {
      var content = view.dom;
      var host = document.getElementById("editor");
      var symbols = document.getElementById("symbols");
      var cmHeight = content ? (content.offsetHeight || 0) : 0;
      var hostHeight = host ? (host.offsetHeight || 0) : 0;
      var innerHeight = window.innerHeight || 0;
      var innerWidth = window.innerWidth || 0;
      var barHeight = symbols ? (symbols.offsetHeight || 0) : 0;
      try {
        if (window.AndPyHost && window.AndPyHost.info) {
          window.AndPyHost.info(
            "inner=" + innerWidth + "x" + innerHeight +
            ", cm=" + cmHeight +
            ", host=" + hostHeight +
            ", symbols=" + barHeight +
            ", doc=" + document.documentElement.offsetHeight +
            ", font=" + currentFont
          );
        }
      } catch (e) {
        // ignore
      }
      if (innerHeight < 10 || cmHeight < 10 || hostHeight < 10) {
        report(
          "编辑器尺寸异常: inner=" + innerWidth + "x" + innerHeight +
          ", CodeMirror 高度=" + cmHeight +
          ", host 高度=" + hostHeight
        );
      }
    }, 700);
  } catch (e) {
    report("Editor init failed: " + (e && (e.stack || e.message) || e));
  }
})();
