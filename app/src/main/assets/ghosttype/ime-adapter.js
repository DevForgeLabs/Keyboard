(function () {
  if (!window.GhostTypeBridge) return;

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
