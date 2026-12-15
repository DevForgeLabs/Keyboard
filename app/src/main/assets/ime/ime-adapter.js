(function () {
  if (!window.GhostTypeBridge || typeof insertText !== 'function') return;

  const textArea = document.getElementById('editor');
  document.body.classList.add('ime-mode');
  const imeStyle = document.createElement('style');
  imeStyle.textContent = `
    .ime-mode .editor-container { display: none !important; }
    .ime-mode .keyboard-wrapper { width: 100%; margin-top: auto; }
    .ime-mode { height: 100dvh; min-height: 100dvh; }
  `;
  document.head.appendChild(imeStyle);

  window.GhostTypeIme = {
    setInitialText(text) {
      textArea.value = String(text || '');
      const end = textArea.value.length;
      textArea.setSelectionRange(end, end);
      updateWordCount();
      checkAutoCapitalize();
      updateSuggestions();
    }
  };

  insertText = function (value) {
    const start = textArea.selectionStart;
    const end = textArea.selectionEnd;
    const current = textArea.value;
    textArea.value = current.slice(0, start) + value + current.slice(end);
    const cursor = start + value.length;
    textArea.setSelectionRange(cursor, cursor);

    if (value === '\n') window.GhostTypeBridge.performEnter();
    else window.GhostTypeBridge.commitText(value);
    updateWordCount();
  };

  deleteBackward = function () {
    const start = textArea.selectionStart;
    const end = textArea.selectionEnd;
    const value = textArea.value;
    let nextValue = value;
    let nextCursor = start;

    if (start !== end) {
      nextValue = value.slice(0, start) + value.slice(end);
    } else if (start > 0) {
      const before = Array.from(value.slice(0, start));
      before.pop();
      const retainedBefore = before.join('');
      nextValue = retainedBefore + value.slice(start);
      nextCursor = retainedBefore.length;
    } else {
      return;
    }

    textArea.value = nextValue;
    textArea.setSelectionRange(nextCursor, nextCursor);
    window.GhostTypeBridge.deleteBackward();
    checkAutoCapitalize();
    updateSuggestions();
    updateWordCount();
  };

  const prototypeAutoCorrect = applyAutoCorrectBeforeSpace;
  applyAutoCorrectBeforeSpace = function () {
    const position = textArea.selectionStart;
    const before = textArea.value.slice(0, position);
    const match = before.match(/([a-zA-Z']+)$/);
    if (match && AUTO_CORRECT[match[1].toLowerCase()]) {
      let replacement = AUTO_CORRECT[match[1].toLowerCase()];
      if (match[1][0] === match[1][0].toUpperCase() && replacement[0] !== replacement[0].toUpperCase()) {
        replacement = replacement[0].toUpperCase() + replacement.slice(1);
      }
      window.GhostTypeBridge.replaceBeforeCursor(Array.from(match[1]).length, replacement);
    }
    prototypeAutoCorrect();
  };

  const prototypeAcceptSuggestion = acceptSuggestion;
  acceptSuggestion = function (word, isReplacingActiveWord) {
    const before = textArea.value.slice(0, textArea.selectionStart);
    if (isReplacingActiveWord) {
      const match = before.match(/([a-zA-Z']+)$/);
      if (match) {
        window.GhostTypeBridge.replaceBeforeCursor(Array.from(match[1]).length, word + ' ');
      } else {
        window.GhostTypeBridge.commitText(word + ' ');
      }
    } else {
      const needsSpace = before.length > 0 && !/\s$/.test(before);
      window.GhostTypeBridge.commitText((needsSpace ? ' ' : '') + word + ' ');
    }
    prototypeAcceptSuggestion(word, isReplacingActiveWord);
  };
})();
