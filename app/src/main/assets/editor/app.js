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

  try {
    var editor = CodeMirror(document.getElementById("editor"), {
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
      },
      getTextBase64: function () {
        return encode(editor.getValue());
      },
      focus: function () {
        editor.focus();
      }
    };

    if (window.AndPyHost && window.AndPyHost.ready) {
      window.AndPyHost.ready();
    }

    try {
      editor.focus();
    } catch (e) {
      // Ignore focus failures; the editor still works when tapped.
    }
  } catch (e) {
    report("Editor init failed: " + (e && (e.stack || e.message) || e));
  }
})();
