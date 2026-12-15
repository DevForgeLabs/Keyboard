(function () {
  // MainActivity also exposes this bridge for clipboard and voice, but it is not an IME.
  // Only enter the compact input-method layout when the native input connection exists.
  if (!window.GhostTypeBridge || typeof window.GhostTypeBridge.commitText !== 'function') return;

  document.body.classList.add('ime-mode');
  window.GhostTypeIme = {
    setInitialText(text) {
      const area = document.getElementById('editor');
      if (!area) return;
      area.value = String(text || '');
      const end = area.value.length;
      area.setSelectionRange(end, end);
      updateWordCount();
      checkAutoCapitalize();
      updateSuggestions();
    }
  };

  // Keep browser text editing from opening a second, system-provided keyboard.
  const editor = document.getElementById('editor');
  const translation = document.getElementById('translationInput');
  [editor, translation].forEach((field) => {
    if (!field) return;
    field.setAttribute('inputmode', 'none');
    field.addEventListener('beforeinput', (event) => {
      // In IME mode, all edits must go through the native input connection.
      if (field === editor && event.inputType === 'insertText' && event.data) {
        event.preventDefault();
        insertText(event.data);
      }
    });
  });
})();
