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

  var editor = null;

  try {
    editor = CodeMirror(document.getElementById("editor"), {
      value: "",
      mode: { name: "python", version: 3, singleLineStringErrors: false },
      lineNumbers: true,
      indentUnit: 4,
      tabSize: 4,
      indentWithTabs: false,
      lineWrapping: true,
      matchBrackets: true,
      autoCloseBrackets: true,
      theme: "material-darker",
      extraKeys: {
        "Enter": "newlineAndIndent",
        "Tab": function (cm) {
          if (cm.somethingSelected()) {
            cm.indentSelection("add");
          } else {
            cm.replaceSelection("    ", "end");
          }
        }
      }
    });

    // Make the hidden input friendlier to code entry on Android keyboards.
    try {
      var input = editor.getInputField();
      input.setAttribute("autocapitalize", "off");
      input.setAttribute("autocorrect", "off");
      input.setAttribute("autocomplete", "off");
      input.setAttribute("spellcheck", "false");
    } catch (e) {
      report("输入框初始化失败: " + (e && (e.stack || e.message) || e));
    }

    function encode(text) {
      return btoa(unescape(encodeURIComponent(text)));
    }

    function decode(base64) {
      return decodeURIComponent(escape(atob(base64)));
    }

    window.AndPyEditor = {
      setTextBase64: function (base64) {
        editor.setValue(decode(base64));
        editor.clearHistory();
        editor.setCursor({ line: 0, ch: 0 });
        fitToWindow();
      },
      getTextBase64: function () {
        return encode(editor.getValue());
      },
      focus: function () {
        editor.focus();
      }
    };

    // Compose can initially expose a zero-sized WebView viewport, which makes
    // CSS `height: 100%` collapse to 0. window.innerHeight is reliable, so size
    // the page explicitly in pixels when layout is ready.
    function fitToWindow() {
      var host = document.getElementById("editor");
      var h = Math.max(window.innerHeight || 0, 1);
      document.documentElement.style.height = h + "px";
      document.body.style.height = h + "px";
      if (host) {
        host.style.height = h + "px";
      }
      editor.setSize("100%", h);
      editor.refresh();
    }

    try {
      fitToWindow();
      window.addEventListener("resize", fitToWindow);
      window.addEventListener("orientationchange", function () {
        setTimeout(fitToWindow, 100);
      });
    } catch (e) {
      report("编辑器尺寸调整失败: " + (e && (e.stack || e.message) || e));
    }

    if (window.AndPyHost && window.AndPyHost.ready) {
      window.AndPyHost.ready();
    }

    try {
      editor.focus();
    } catch (e) {
      // Ignore focus failures; the editor still works when tapped.
    }

    setTimeout(fitToWindow, 100);
    setTimeout(function () {
      var host = document.getElementById("editor");
      var cmHeight = editor.getWrapperElement().offsetHeight || 0;
      var hostHeight = host ? (host.offsetHeight || 0) : 0;
      var innerHeight = window.innerHeight || 0;
      var innerWidth = window.innerWidth || 0;
      try {
        if (window.AndPyHost && window.AndPyHost.info) {
          window.AndPyHost.info(
            "inner=" + innerWidth + "x" + innerHeight +
            ", CodeMirror=" + cmHeight +
            ", host=" + hostHeight +
            ", doc=" + document.documentElement.offsetHeight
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
