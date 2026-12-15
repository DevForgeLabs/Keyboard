const editor = document.getElementById('editor');
const keyRowsContainer = document.getElementById('keyRows');
const suggestionBar = document.getElementById('suggestionBar');
const emojiGrid = document.getElementById('emojiGrid');
const wordCountEl = document.getElementById('wordCount');
const soundBtn = document.getElementById('soundBtn');

// Keyboard State
let currentLayout = 'letters'; // 'letters' | 'symbols' | 'symbols2'
let shiftState = 1; // 0: lowercase, 1: single-char shift, 2: caps lock
let emojiOpen = false;
let soundEnabled = true;
let lastShiftTap = 0;
let lastSpaceTap = 0;
let backspaceTimer = null;
let backspaceInterval = null;

// Layouts
const LAYOUTS = {
  letters: [
    ['q', 'w', 'e', 'r', 't', 'y', 'u', 'i', 'o', 'p'],
    ['a', 's', 'd', 'f', 'g', 'h', 'j', 'k', 'l'],
    ['SHIFT', 'z', 'x', 'c', 'v', 'b', 'n', 'm', 'BACKSPACE'],
    ['?123', 'EMOJI', ',', 'SPACE', '.', 'ENTER']
  ],
  symbols: [
    ['1', '2', '3', '4', '5', '6', '7', '8', '9', '0'],
    ['@', '#', '$', '_', '&', '-', '+', '(', ')', '/'],
    ['=\\<', '*', '"', "'", ':', ';', '!', '?', 'BACKSPACE'],
    ['ABC', 'EMOJI', ',', 'SPACE', '.', 'ENTER']
  ],
  symbols2: [
    ['~', '`', '|', '•', '√', 'π', '÷', '×', '¶', 'Δ'],
    ['£', '¢', '€', '¥', '^', '°', '=', '{', '}', '\\'],
    ['?123', '%', '©', '®', '™', '✓', '[', ']', 'BACKSPACE'],
    ['ABC', 'EMOJI', '<', 'SPACE', '>', 'ENTER']
  ]
};

const EMOJIS = [
  '😀','😂','🥰','😎','🤔','😭','🔥','✨','👍','🙏','❤️','💯',
  '🎉','🚀','💻','⚡','✅','❌','👀','🤝','🙌','😅','😴','🤯',
  '🥳','🤩','😤','🫡','🫶','💡','📌','🎯','📱','⌨️','🛠️','🌟'
];

// Core Dictionary + Bigram Next-Word Predictions + Auto-Corrections
const DICTIONARY = new Set([
  'the','be','to','of','and','a','in','that','have','i','it','for','not','on','with','he','as','you',
  'do','at','this','but','his','by','from','they','we','say','her','she','or','an','will','my','one',
  'all','would','there','their','what','so','up','out','if','about','who','get','which','go','me',
  'when','make','can','like','time','no','just','him','know','take','people','into','year','your',
  'good','some','could','them','see','other','than','then','now','look','only','come','its','over',
  'think','also','back','after','use','two','how','our','work','first','well','way','even','new',
  'want','because','any','these','give','day','most','us','hello','hey','thanks','thank','please',
  'sorry','yes','yeah','okay','sure','great','awesome','nice','cool','love','happy','today','tomorrow',
  'tonight','morning','night','friend','family','school','project','code','keyboard','android','app',
  'build','test','update','working','ready','complete','function','suggestion','feature','fast','clean'
]);

const NEXT_WORD_MAP = {
  'i': ['am', 'have', 'will', 'think', 'need', 'want'],
  'how': ['are', 'is', 'to', 'do', 'much'],
  'are': ['you', 'we', 'they', 'there'],
  'thank': ['you', 'you!', 'goodness'],
  'thanks': ['for', 'a', 'so'],
  'good': ['morning', 'night', 'job', 'luck', 'idea'],
  'what': ['is', 'are', 'do', 'about', 'happened'],
  'can': ['you', 'i', 'we', 'be'],
  'let': ['me', 'us', 'it'],
  'it': ['is', 'was', 'will', 'works'],
  'this': ['is', 'was', 'will', 'looks'],
  'in': ['the', 'a', 'my', 'this'],
  'to': ['the', 'be', 'do', 'make', 'get']
};

const AUTO_CORRECT = {
  'teh': 'the',
  'recieve': 'receive',
  'adn': 'and',
  'taht': 'that',
  'waht': 'what',
  'wiht': 'with',
  'yuor': 'your',
  'yuo': 'you',
  'im': "I'm",
  'dont': "don't",
  'cant': "can't",
  'wont': "won't",
  'ive': "I've",
  'its': "it's",
  'thx': 'thanks',
  'pls': 'please',
  'plz': 'please'
};

// Audio click feedback via Web Audio API (zero external files)
const audioCtx = new (window.AudioContext || window.webkitAudioContext)();
function playClickSound() {
  if (!soundEnabled) return;
  if (audioCtx.state === 'suspended') audioCtx.resume();
  const osc = audioCtx.createOscillator();
  const gain = audioCtx.createGain();
  osc.type = 'triangle';
  osc.frequency.setValueAtTime(160, audioCtx.currentTime);
  osc.frequency.exponentialRampToValueAtTime(45, audioCtx.currentTime + 0.025);
  gain.gain.setValueAtTime(0.08, audioCtx.currentTime);
  gain.gain.exponentialRampToValueAtTime(0.001, audioCtx.currentTime + 0.025);
  osc.connect(gain);
  gain.connect(audioCtx.destination);
  osc.start();
  osc.stop(audioCtx.currentTime + 0.025);
}

// Initialize Emoji Grid
function initEmojis() {
  emojiGrid.innerHTML = '';
  EMOJIS.forEach(emoji => {
    const btn = document.createElement('div');
    btn.className = 'emoji-btn';
    btn.textContent = emoji;
    btn.addEventListener('pointerdown', (e) => {
      e.preventDefault();
      playClickSound();
      insertText(emoji);
    });
    emojiGrid.appendChild(btn);
  });
}

// Render Keyboard Keys
function renderKeyboard() {
  keyRowsContainer.innerHTML = '';
  const rows = LAYOUTS[currentLayout];

  rows.forEach((row, rowIndex) => {
    const rowEl = document.createElement('div');
    rowEl.className = 'key-row';
    if (rowIndex === 1 && currentLayout === 'letters') {
      rowEl.style.padding = '0 14px';
    }

    row.forEach(keyVal => {
      const keyEl = document.createElement('div');
      keyEl.className = 'key';

      let displayLabel = keyVal;
      if (keyVal === 'SHIFT') {
        keyEl.classList.add('special', 'wide-15');
        if (shiftState > 0) keyEl.classList.add('active-state');
        displayLabel = shiftState === 2 ? '⇪' : '⇧';
      } else if (keyVal === 'BACKSPACE') {
        keyEl.classList.add('special', 'wide-15');
        displayLabel = '⌫';
      } else if (keyVal === '?123' || keyVal === 'ABC' || keyVal === '=\\<') {
        keyEl.classList.add('special', 'wide-15');
      } else if (keyVal === 'EMOJI') {
        keyEl.classList.add('special');
        if (emojiOpen) keyEl.classList.add('active-state');
        displayLabel = '☺';
      } else if (keyVal === 'SPACE') {
        keyEl.classList.add('space');
        displayLabel = 'English (US)';
      } else if (keyVal === 'ENTER') {
        keyEl.classList.add('enter');
        displayLabel = '↵';
      } else if (currentLayout === 'letters' && shiftState > 0) {
        displayLabel = keyVal.toUpperCase();
      }

      keyEl.textContent = displayLabel;

      // Pointer Events for fast touch response + hold-to-delete
      keyEl.addEventListener('pointerdown', (e) => {
        e.preventDefault();
        playClickSound();
        keyEl.classList.add('pressed');

        if (keyVal === 'BACKSPACE') {
          deleteBackward();
          backspaceTimer = setTimeout(() => {
            backspaceInterval = setInterval(deleteBackward, 55);
          }, 380);
        } else {
          if (keyVal.length === 1 && keyVal !== ' ') {
            showKeyPopup(keyEl, displayLabel);
          }
          handleKeyPress(keyVal, displayLabel);
        }
      });

      const releaseKey = () => {
        keyEl.classList.remove('pressed');
        removeKeyPopup(keyEl);
        if (keyVal === 'BACKSPACE') {
          clearTimeout(backspaceTimer);
          clearInterval(backspaceInterval);
        }
      };

      keyEl.addEventListener('pointerup', releaseKey);
      keyEl.addEventListener('pointerleave', releaseKey);
      keyEl.addEventListener('pointercancel', releaseKey);

      rowEl.appendChild(keyEl);
    });

    keyRowsContainer.appendChild(rowEl);
  });
}

function showKeyPopup(keyEl, char) {
  removeKeyPopup(keyEl);
  const popup = document.createElement('div');
  popup.className = 'key-popup';
  popup.textContent = char;
  keyEl.appendChild(popup);
}

function removeKeyPopup(keyEl) {
  const existing = keyEl.querySelector('.key-popup');
  if (existing) existing.remove();
}

// Key Action Handler
function handleKeyPress(keyVal, displayLabel) {
  if (keyVal === 'SHIFT') {
    const now = Date.now();
    if (now - lastShiftTap < 300) {
      shiftState = 2; // Caps Lock
    } else {
      shiftState = shiftState === 0 ? 1 : 0;
    }
    lastShiftTap = now;
    renderKeyboard();
    return;
  }

  if (keyVal === '?123') {
    currentLayout = 'symbols';
    emojiOpen = false;
    emojiGrid.classList.remove('open');
    renderKeyboard();
    return;
  }

  if (keyVal === '=\\<') {
    currentLayout = 'symbols2';
    renderKeyboard();
    return;
  }

  if (keyVal === 'ABC') {
    currentLayout = 'letters';
    renderKeyboard();
    return;
  }

  if (keyVal === 'EMOJI') {
    emojiOpen = !emojiOpen;
    emojiGrid.classList.toggle('open', emojiOpen);
    renderKeyboard();
    return;
  }

  if (keyVal === 'SPACE') {
    const now = Date.now();
    const textBefore = editor.value.slice(0, editor.selectionStart);

    // Double-tap space inserts period + space
    if (now - lastSpaceTap < 320 && /[a-zA-Z0-9]$/.test(textBefore.trimEnd()) && textBefore.endsWith(' ')) {
      deleteBackward();
      insertText('. ');
      lastSpaceTap = 0;
      checkAutoCapitalize();
      updateSuggestions();
      return;
    }
    lastSpaceTap = now;

    // Auto-correct the word just typed before inserting space
    applyAutoCorrectBeforeSpace();
    insertText(' ');
    checkAutoCapitalize();
    updateSuggestions();
    return;
  }

  if (keyVal === 'ENTER') {
    applyAutoCorrectBeforeSpace();
    insertText('\n');
    checkAutoCapitalize();
    updateSuggestions();
    return;
  }

  // Standard character input
  insertText(displayLabel);

  // Revert single-shot shift back to lowercase
  if (currentLayout === 'letters' && shiftState === 1) {
    shiftState = 0;
    renderKeyboard();
  }

  // Auto-capitalize after sentence-ending punctuation
  if (['.', '!', '?'].includes(displayLabel)) {
    shiftState = 1;
    renderKeyboard();
  }

  updateSuggestions();
}

// Text Manipulation at Caret Position
function insertText(str) {
  editor.focus();
  const start = editor.selectionStart;
  const end = editor.selectionEnd;
  const val = editor.value;
  editor.value = val.slice(0, start) + str + val.slice(end);
  const newPos = start + str.length;
  editor.setSelectionRange(newPos, newPos);
  updateWordCount();
}

function deleteBackward() {
  editor.focus();
  const start = editor.selectionStart;
  const end = editor.selectionEnd;
  const val = editor.value;

  if (start !== end) {
    editor.value = val.slice(0, start) + val.slice(end);
    editor.setSelectionRange(start, start);
  } else if (start > 0) {
    // Handle multi-byte emojis safely
    const chars = Array.from(val.slice(0, start));
    chars.pop();
    const newBefore = chars.join('');
    editor.value = newBefore + val.slice(start);
    editor.setSelectionRange(newBefore.length, newBefore.length);
  }

  checkAutoCapitalize();
  updateSuggestions();
  updateWordCount();
}

function checkAutoCapitalize() {
  if (currentLayout !== 'letters' || shiftState === 2) return;
  const textBefore = editor.value.slice(0, editor.selectionStart);
  if (textBefore.length === 0 || /[.!?]\s+$/.test(textBefore) || /\n$/.test(textBefore)) {
    shiftState = 1;
    renderKeyboard();
  }
}

function applyAutoCorrectBeforeSpace() {
  const pos = editor.selectionStart;
  const before = editor.value.slice(0, pos);
  const match = before.match(/([a-zA-Z']+)$/);
  if (!match) return;

  const rawWord = match[1];
  const lower = rawWord.toLowerCase();
  if (AUTO_CORRECT[lower]) {
    let replacement = AUTO_CORRECT[lower];
    if (rawWord[0] === rawWord[0].toUpperCase() && replacement[0] !== replacement[0].toUpperCase()) {
      replacement = replacement[0].toUpperCase() + replacement.slice(1);
    }
    const startIdx = pos - rawWord.length;
    editor.value = editor.value.slice(0, startIdx) + replacement + editor.value.slice(pos);
    const newPos = startIdx + replacement.length;
    editor.setSelectionRange(newPos, newPos);
  }
}

// Predictive Engine: Prefix Completion + Next-Word Bigrams
function updateSuggestions() {
  const pos = editor.selectionStart;
  const before = editor.value.slice(0, pos);
  const currentWordMatch = before.match(/([a-zA-Z']+)$/);

  let suggestions = [];

  if (currentWordMatch) {
    // Mode 1: Completing active word
    const prefix = currentWordMatch[1];
    const lowerPrefix = prefix.toLowerCase();
    const isCapitalized = prefix[0] === prefix[0].toUpperCase();

    // Check autocorrect candidate first
    if (AUTO_CORRECT[lowerPrefix]) {
      suggestions.push(AUTO_CORRECT[lowerPrefix]);
    }

    // Prefix matches from dictionary
    const matches = Array.from(DICTIONARY)
      .filter(w => w.startsWith(lowerPrefix) && w !== lowerPrefix)
      .sort((a, b) => a.length - b.length);

    for (const m of matches) {
      const formatted = isCapitalized ? m[0].toUpperCase() + m.slice(1) : m;
      if (!suggestions.includes(formatted)) suggestions.push(formatted);
      if (suggestions.length >= 3) break;
    }

    // Pad remaining slots with literal typed word
    if (!suggestions.includes(prefix)) {
      suggestions.unshift(prefix);
    }
    suggestions = suggestions.slice(0, 3);
  } else {
    // Mode 2: Next-word prediction after space/punctuation
    const prevWords = before.trim().split(/\s+/);
    const lastWord = (prevWords[prevWords.length - 1] || '').replace(/[^a-zA-Z']/g, '').toLowerCase();

    if (NEXT_WORD_MAP[lastWord]) {
      suggestions = [...NEXT_WORD_MAP[lastWord]].slice(0, 3);
    } else {
      suggestions = ['I', 'The', 'And'];
    }

    if (shiftState > 0) {
      suggestions = suggestions.map(w => w[0].toUpperCase() + w.slice(1));
    }
  }

  renderSuggestions(suggestions, Boolean(currentWordMatch));
}

function renderSuggestions(words, isReplacingActiveWord) {
  suggestionBar.innerHTML = '';
  words.forEach((word, index) => {
    if (index > 0) {
      const div = document.createElement('div');
      div.className = 'divider';
      suggestionBar.appendChild(div);
    }
    const item = document.createElement('div');
    item.className = 'suggestion-item' + (index === 0 ? ' primary' : '');
    item.textContent = word;
    item.addEventListener('pointerdown', (e) => {
      e.preventDefault();
      playClickSound();
      acceptSuggestion(word, isReplacingActiveWord);
    });
    suggestionBar.appendChild(item);
  });
}

function acceptSuggestion(word, isReplacingActiveWord) {
  const pos = editor.selectionStart;
  const before = editor.value.slice(0, pos);
  const after = editor.value.slice(pos);

  DICTIONARY.add(word.toLowerCase());

  if (isReplacingActiveWord) {
    const replacedBefore = before.replace(/([a-zA-Z']+)$/, word + ' ');
    editor.value = replacedBefore + after;
    editor.setSelectionRange(replacedBefore.length, replacedBefore.length);
  } else {
    const needsSpace = before.length > 0 && !/\s$/.test(before);
    const insertion = (needsSpace ? ' ' : '') + word + ' ';
    editor.value = before + insertion + after;
    const newPos = before.length + insertion.length;
    editor.setSelectionRange(newPos, newPos);
  }

  if (shiftState === 1) {
    shiftState = 0;
    renderKeyboard();
  }
  updateSuggestions();
  updateWordCount();
}

function updateWordCount() {
  const words = editor.value.trim().split(/\s+/).filter(Boolean);
  wordCountEl.textContent = words.length;
}

// Toolbar Actions
soundBtn.addEventListener('click', () => {
  soundEnabled = !soundEnabled;
  soundBtn.textContent = soundEnabled ? 'Sound: ON' : 'Sound: OFF';
});

document.getElementById('learnBtn').addEventListener('click', () => {
  const words = editor.value.toLowerCase().match(/[a-z']{2,}/g) || [];
  words.forEach(w => DICTIONARY.add(w));
  const btn = document.getElementById('learnBtn');
  btn.textContent = `Learned (${words.length})`;
  setTimeout(() => (btn.textContent = 'Learn Words'), 1400);
});

document.getElementById('copyBtn').addEventListener('click', () => {
  navigator.clipboard.writeText(editor.value);
  const btn = document.getElementById('copyBtn');
  btn.textContent = 'Copied!';
  setTimeout(() => (btn.textContent = 'Copy'), 1200);
});

document.getElementById('clearBtn').addEventListener('click', () => {
  editor.value = '';
  shiftState = 1;
  renderKeyboard();
  updateSuggestions();
  updateWordCount();
});

// Keep suggestions synced when user taps anywhere inside textarea
editor.addEventListener('click', () => {
  checkAutoCapitalize();
  updateSuggestions();
});

// Boot
initEmojis();
renderKeyboard();
updateSuggestions();
