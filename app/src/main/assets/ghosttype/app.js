const editor = document.getElementById('editor');
const translationInput = document.getElementById('translationInput');
const keyRowsContainer = document.getElementById('keyRows');
const suggestionBar = document.getElementById('suggestionBar');
const emojiGrid = document.getElementById('emojiGrid');
const wordCountEl = document.getElementById('wordCount');
const soundBtn = document.getElementById('soundBtn');
const settingsBackdrop = document.getElementById('settingsBackdrop');
const translationBackdrop = document.getElementById('translationBackdrop');
const toastEl = document.getElementById('toast');

let currentLayout = 'letters';
let shiftState = 1;
let emojiOpen = false;
let soundEnabled = true;
let lastShiftTap = 0;
let lastSpaceTap = 0;
let backspaceTimer = null;
let backspaceInterval = null;
let activeTarget = 'editor';
let cursorMode = 'word';
let mousepadSensitivity = 1;
let sessionLearnedWords = new Set();
let toastTimer = null;
let audioCtx = null;
let padLastX = 0;
let padLastY = 0;
let padCarryX = 0;
let padCarryY = 0;
let padDragged = false;

const LAYOUTS = {
  letters: [
    ['q','w','e','r','t','y','u','i','o','p'],
    ['a','s','d','f','g','h','j','k','l'],
    ['SHIFT','z','x','c','v','b','n','m','BACKSPACE'],
    ['?123','EMOJI',',','SPACE','.','ENTER']
  ],
  symbols: [
    ['1','2','3','4','5','6','7','8','9','0'],
    ['@','#','$','_','&','-','+','(',')','/'],
    ['=\\<','*','"',"'",':',';','!','?','BACKSPACE'],
    ['ABC','EMOJI',',','SPACE','.','ENTER']
  ],
  symbols2: [
    ['~','`','|','•','√','π','÷','×','¶','Δ'],
    ['£','¢','€','¥','^','°','=','{','}','\\'],
    ['?123','%','©','®','™','✓','[',']','BACKSPACE'],
    ['ABC','EMOJI','<','SPACE','>', 'ENTER']
  ]
};
const EMOJIS = [
  '😀','😂','🥰','😎','🤔','😭','🔥','✨','👍','🙏','❤️','💯',
  '🎉','🚀','💻','⚡','✅','❌','👀','🤝','🙌','😅','😴','🤯',
  '🥳','🤩','😤','🫡','🫶','💡','📌','🎯','📱','⌨️','🛠️','🌟'
];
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
  'build','test','update','working','ready','complete','function','suggestion','feature','fast','clean',
  'privacy','private','offline','phone','india','hindi','english','hinglish','water','food','home','help'
]);
const NEXT_WORD_MAP = {
  i:['am','have','will','think','need','want'], how:['are','is','to','do','much'], are:['you','we','they','there'],
  thank:['you','you!','goodness'], thanks:['for','a','so'], good:['morning','night','job','luck','idea'],
  what:['is','are','do','about','happened'], can:['you','i','we','be'], let:['me','us','it'],
  it:['is','was','will','works'], this:['is','was','will','looks'], in:['the','a','my','this'],
  to:['the','be','do','make','get'], a:['good','new','little','lot'], you:['can','are','have','will'],
  we:['can','are','will','have'], please:['help','send','let','call'],
  namaste:['aap','kaise','ji'], kya:['aap','hai','kar','hua'], kaise:['ho','hain','hai'],
  aap:['kaise','kya','hain','ho'], main:['theek','ghar','ja','hoon']
};
const AUTO_CORRECT = {
  teh:'the', recieve:'receive', adn:'and', taht:'that', waht:'what', wiht:'with', yuor:'your', yuo:'you',
  im:"I'm", dont:"don't", cant:"can't", wont:"won't", ive:"I've", its:"it's", thx:'thanks', pls:'please', plz:'please',
  becuase:'because', freind:'friend', tommorow:'tomorrow', definately:'definitely', seperate:'separate',
  accomodate:'accommodate', goverment:'government', langauge:'language', privicy:'privacy'
};

// Offline-only helper lexicons: no remote translation service is used.
const EN_HI_PHRASES = {
  'how are you':'आप कैसे हैं','what are you doing':'आप क्या कर रहे हैं','thank you so much':'आपका बहुत बहुत धन्यवाद',
  'thank you':'धन्यवाद','good morning':'सुप्रभात','good night':'शुभ रात्रि','see you tomorrow':'कल मिलते हैं',
  'i am fine':'मैं ठीक हूँ','please help me':'कृपया मेरी मदद करें','no problem':'कोई बात नहीं',
  'where are you':'आप कहाँ हैं','i love you':'मैं तुमसे प्यार करता हूँ','what is your name':'आपका नाम क्या है',
  'how is your day':'आपका दिन कैसा है','good afternoon':'शुभ दोपहर','i need help':'मुझे मदद चाहिए'
};
const EN_HI = {
  hello:'नमस्ते', hi:'नमस्ते', bye:'अलविदा', yes:'हाँ', no:'नहीं', please:'कृपया', sorry:'माफ़', thank:'धन्यवाद', thanks:'धन्यवाद',
  you:'आप', how:'कैसे', are:'हैं', i:'मैं', we:'हम', my:'मेरा', your:'आपका', what:'क्या', where:'कहाँ', when:'कब', why:'क्यों',
  good:'अच्छा', morning:'सुबह', afternoon:'दोपहर', night:'रात', friend:'दोस्त', home:'घर', water:'पानी', food:'खाना', work:'काम',
  today:'आज', tomorrow:'कल', now:'अभी', help:'मदद', love:'प्यार', is:'है', am:'हूँ', have:'पास', name:'नाम', book:'किताब',
  phone:'फ़ोन', message:'संदेश', fine:'ठीक', and:'और', or:'या', but:'लेकिन', with:'साथ', this:'यह', that:'वह', come:'आओ', go:'जाओ',
  beautiful:'सुंदर', fast:'तेज़', family:'परिवार', mother:'माँ', father:'पिता', brother:'भाई', sister:'बहन', please:'कृपया',
  send:'भेजो', call:'फ़ोन', me:'मुझे', need:'चाहिए', love:'प्यार', private:'निजी', keyboard:'कीबोर्ड', hindi:'हिन्दी', english:'अंग्रेज़ी'
};
const EN_ROMAN = {
  hello:'namaste', hi:'namaste', bye:'alvida', yes:'haan', no:'nahi', please:'kripya', sorry:'maaf', thank:'dhanyavaad', thanks:'dhanyavaad',
  you:'aap', how:'kaise', are:'hain', i:'main', we:'hum', my:'mera', your:'aapka', what:'kya', where:'kahan', when:'kab', why:'kyon',
  good:'achha', morning:'subah', afternoon:'dopahar', night:'raat', friend:'dost', home:'ghar', water:'paani', food:'khaana', work:'kaam',
  today:'aaj', tomorrow:'kal', now:'abhi', help:'madad', love:'pyaar', is:'hai', am:'hoon', have:'paas', name:'naam', book:'kitaab',
  phone:'phone', message:'sandesh', fine:'theek', and:'aur', or:'ya', but:'lekin', with:'saath', this:'yeh', that:'woh', come:'aao', go:'jao',
  beautiful:'sundar', fast:'tez', family:'parivaar', mother:'maa', father:'pita', brother:'bhai', sister:'behen', send:'bhejo', call:'phone',
  me:'mujhe', need:'chahiye', private:'niji', keyboard:'keyboard', hindi:'hindi', english:'angrezi'
};
const HI_ROMAN = {
  'नमस्ते':'namaste','अलविदा':'alvida','हाँ':'haan','नहीं':'nahi','कृपया':'kripya','माफ़':'maaf','धन्यवाद':'dhanyavaad','आप':'aap',
  'कैसे':'kaise','हैं':'hain','मैं':'main','हम':'hum','मेरा':'mera','आपका':'aapka','क्या':'kya','कहाँ':'kahan','कब':'kab','क्यों':'kyon',
  'अच्छा':'achha','सुबह':'subah','दोपहर':'dopahar','रात':'raat','दोस्त':'dost','घर':'ghar','पानी':'paani','खाना':'khaana','काम':'kaam',
  'आज':'aaj','कल':'kal','अभी':'abhi','मदद':'madad','प्यार':'pyaar','है':'hai','हूँ':'hoon','नाम':'naam','किताब':'kitaab','फ़ोन':'phone',
  'संदेश':'sandesh','ठीक':'theek','और':'aur','या':'ya','लेकिन':'lekin','साथ':'saath','यह':'yeh','वह':'woh','आओ':'aao','जाओ':'jao',
  'सुंदर':'sundar','तेज़':'tez','परिवार':'parivaar','माँ':'maa','पिता':'pita','भाई':'bhai','बहन':'behen','भेजो':'bhejo','मुझे':'mujhe','चाहिए':'chahiye'
};
const HINGLISH_EN = Object.fromEntries(Object.entries(EN_ROMAN).map(([en, roman]) => [roman, en]));
const HI_EN = Object.fromEntries(Object.entries(EN_HI).map(([en, hi]) => [hi.toLowerCase(), en]));
const HI_TO_ROMAN = HI_ROMAN;
const ROMAN_HI = Object.fromEntries(Object.entries(HI_ROMAN).map(([hi, roman]) => [roman, hi]));
const HI_PHRASES = Object.fromEntries(Object.entries(EN_HI_PHRASES).map(([en, hi]) => [hi.toLowerCase(), en]));
const ROMAN_PHRASES = {
  'kaise ho':'how are you','aap kaise hain':'how are you','kya kar rahe hain':'what are you doing',
  'bahut bahut dhanyavaad':'thank you so much','dhanyavaad':'thank you','suprabhat':'good morning','shubh ratri':'good night',
  'kal milte hain':'see you tomorrow','main theek hoon':'i am fine','kripya meri madad karein':'please help me',
  'koi baat nahi':'no problem','aap kahan hain':'where are you','main tumse pyaar karta hoon':'i love you',
  'aapka naam kya hai':'what is your name','mujhe madad chahiye':'i need help'
};
const EN_ROMAN_PHRASES = {
  'how are you':'aap kaise hain','what are you doing':'aap kya kar rahe hain','thank you so much':'bahut bahut dhanyavaad',
  'thank you':'dhanyavaad','good morning':'suprabhat','good night':'shubh ratri','see you tomorrow':'kal milte hain',
  'i am fine':'main theek hoon','please help me':'kripya meri madad karein','no problem':'koi baat nahi',
  'where are you':'aap kahan hain','i love you':'main tumse pyaar karta hoon','what is your name':'aapka naam kya hai','i need help':'mujhe madad chahiye'
};

function activeEditor() { return activeTarget === 'translation' && !translationBackdrop.hidden ? translationInput : editor; }
function isImeMode() { return document.body.classList.contains('ime-mode'); }
function toast(message) {
  toastEl.textContent = message;
  toastEl.classList.add('show');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => toastEl.classList.remove('show'), 1900);
}
function playClickSound() {
  if (!soundEnabled) return;
  try {
    const AudioContextClass = window.AudioContext || window.webkitAudioContext;
    if (!AudioContextClass) return;
    audioCtx ||= new AudioContextClass();
    if (audioCtx.state === 'suspended') audioCtx.resume();
    const osc = audioCtx.createOscillator();
    const gain = audioCtx.createGain();
    osc.type = 'triangle';
    osc.frequency.setValueAtTime(160, audioCtx.currentTime);
    osc.frequency.exponentialRampToValueAtTime(45, audioCtx.currentTime + .025);
    gain.gain.setValueAtTime(.08, audioCtx.currentTime);
    gain.gain.exponentialRampToValueAtTime(.001, audioCtx.currentTime + .025);
    osc.connect(gain); gain.connect(audioCtx.destination); osc.start(); osc.stop(audioCtx.currentTime + .025);
  } catch (_) { /* Audio is optional; typing must continue if a WebView lacks Web Audio. */ }
}
function renderKeyboard() {
  keyRowsContainer.innerHTML = '';
  LAYOUTS[currentLayout].forEach((row, rowIndex) => {
    const rowEl = document.createElement('div');
    rowEl.className = 'key-row';
    if (rowIndex === 1 && currentLayout === 'letters') rowEl.style.padding = '0 14px';
    row.forEach(keyVal => {
      const keyEl = document.createElement('button');
      keyEl.type = 'button';
      keyEl.className = 'key';
      let label = keyVal;
      if (keyVal === 'SHIFT') { keyEl.classList.add('special','wide-15'); if (shiftState) keyEl.classList.add('active-state'); label = shiftState === 2 ? '⇪' : '⇧'; }
      else if (keyVal === 'BACKSPACE') { keyEl.classList.add('special','wide-15'); label = '⌫'; }
      else if (['?123','ABC','=\\<'].includes(keyVal)) keyEl.classList.add('special','wide-15');
      else if (keyVal === 'EMOJI') { keyEl.classList.add('special'); if (emojiOpen) keyEl.classList.add('active-state'); label = '☺'; }
      else if (keyVal === 'SPACE') { keyEl.classList.add('space'); label = 'SPACE'; }
      else if (keyVal === 'ENTER') { keyEl.classList.add('enter'); label = '↵'; }
      else if (currentLayout === 'letters' && shiftState > 0) label = keyVal.toUpperCase();
      keyEl.textContent = label;
      keyEl.addEventListener('pointerdown', event => {
        event.preventDefault(); playClickSound(); keyEl.classList.add('pressed');
        if (keyVal === 'BACKSPACE') {
          deleteBackward();
          backspaceTimer = setTimeout(() => { backspaceInterval = setInterval(deleteBackward, 55); }, 380);
        } else {
          if (keyVal.length === 1 && keyVal !== ' ') showKeyPopup(keyEl, label);
          handleKeyPress(keyVal, label);
        }
      });
      const release = () => {
        keyEl.classList.remove('pressed'); removeKeyPopup(keyEl);
        if (keyVal === 'BACKSPACE') { clearTimeout(backspaceTimer); clearInterval(backspaceInterval); }
      };
      keyEl.addEventListener('pointerup', release); keyEl.addEventListener('pointerleave', release); keyEl.addEventListener('pointercancel', release);
      rowEl.appendChild(keyEl);
    });
    keyRowsContainer.appendChild(rowEl);
  });
}
function showKeyPopup(key, character) { removeKeyPopup(key); const popup = document.createElement('span'); popup.className = 'key-popup'; popup.textContent = character; key.appendChild(popup); }
function removeKeyPopup(key) { const popup = key.querySelector('.key-popup'); if (popup) popup.remove(); }
function initEmojis() {
  emojiGrid.innerHTML = '';
  EMOJIS.forEach(emoji => {
    const item = document.createElement('button'); item.type='button'; item.className='emoji-btn'; item.textContent=emoji;
    item.addEventListener('pointerdown', event => { event.preventDefault(); playClickSound(); insertText(emoji); });
    emojiGrid.appendChild(item);
  });
}
function setLayout(next) { currentLayout = next; if (next !== 'letters') emojiOpen = false; emojiGrid.classList.toggle('open', emojiOpen); renderKeyboard(); }
function handleKeyPress(keyVal, displayLabel) {
  if (keyVal === 'SHIFT') {
    const now = Date.now(); shiftState = now - lastShiftTap < 300 ? 2 : (shiftState === 0 ? 1 : 0); lastShiftTap = now; renderKeyboard(); return;
  }
  if (keyVal === '?123') { setLayout('symbols'); return; }
  if (keyVal === '=\\<') { setLayout('symbols2'); return; }
  if (keyVal === 'ABC') { setLayout('letters'); return; }
  if (keyVal === 'EMOJI') { emojiOpen = !emojiOpen; emojiGrid.classList.toggle('open', emojiOpen); renderKeyboard(); return; }
  const target = activeEditor();
  if (keyVal === 'SPACE') {
    const now = Date.now(); const before = target.value.slice(0, target.selectionStart);
    if (now - lastSpaceTap < 320 && /[a-zA-Z0-9]$/.test(before.trimEnd()) && before.endsWith(' ')) {
      deleteBackward(); insertText('. '); lastSpaceTap = 0; checkAutoCapitalize(); updateSuggestions(); return;
    }
    lastSpaceTap = now; applyAutoCorrectBeforeSpace(); insertText(' '); checkAutoCapitalize(); updateSuggestions(); return;
  }
  if (keyVal === 'ENTER') {
    if (activeTarget === 'translation' && !translationBackdrop.hidden) { translateOffline(); return; }
    applyAutoCorrectBeforeSpace(); insertText('\n'); checkAutoCapitalize(); updateSuggestions(); return;
  }
  insertText(displayLabel);
  if (currentLayout === 'letters' && shiftState === 1) { shiftState = 0; renderKeyboard(); }
  if (['.','!','?'].includes(displayLabel)) { shiftState = 1; renderKeyboard(); }
  updateSuggestions();
}
function insertText(value) {
  const target = activeEditor();
  const start = target.selectionStart ?? target.value.length;
  const end = target.selectionEnd ?? start;
  target.value = target.value.slice(0,start) + value + target.value.slice(end);
  const cursor = start + value.length; target.setSelectionRange(cursor,cursor);
  if (isImeMode() && activeTarget === 'editor' && window.GhostTypeBridge) {
    if (value === '\n') window.GhostTypeBridge.performEnter(); else window.GhostTypeBridge.commitText(value);
  }
  updateWordCount();
  if (activeTarget === 'translation') updateTranslationPreview();
}
function deleteBackward() {
  const target = activeEditor(); const start=target.selectionStart ?? target.value.length; const end=target.selectionEnd ?? start; const value=target.value;
  if (start === end && start <= 0) return;
  let nextValue, nextCursor=start;
  if (start !== end) nextValue=value.slice(0,start)+value.slice(end);
  else { const chars=Array.from(value.slice(0,start)); chars.pop(); const head=chars.join(''); nextValue=head+value.slice(start); nextCursor=head.length; }
  target.value=nextValue; target.setSelectionRange(nextCursor,nextCursor);
  if (isImeMode() && activeTarget === 'editor') window.GhostTypeBridge?.deleteBackward();
  checkAutoCapitalize(); updateSuggestions(); updateWordCount(); if(activeTarget==='translation') updateTranslationPreview();
}
function checkAutoCapitalize() {
  if (activeTarget !== 'editor' || currentLayout !== 'letters' || shiftState === 2) return;
  const before=editor.value.slice(0,editor.selectionStart);
  if(!before.length || /[.!?]\s+$/.test(before) || /\n$/.test(before)){ shiftState=1; renderKeyboard(); }
}
function applyAutoCorrectBeforeSpace() {
  const target=activeEditor(); const pos=target.selectionStart ?? target.value.length; const before=target.value.slice(0,pos); const match=before.match(/([a-zA-Z']+)$/); if(!match) return;
  const raw=match[1], lower=raw.toLowerCase(); if(!AUTO_CORRECT[lower]) return;
  let replacement=AUTO_CORRECT[lower]; if(raw[0]===raw[0].toUpperCase() && replacement[0]!==replacement[0].toUpperCase()) replacement=replacement[0].toUpperCase()+replacement.slice(1);
  const from=pos-raw.length; target.value=target.value.slice(0,from)+replacement+target.value.slice(pos); const cursor=from+replacement.length; target.setSelectionRange(cursor,cursor);
  if(isImeMode() && activeTarget==='editor') window.GhostTypeBridge?.replaceBeforeCursor(Array.from(raw).length,replacement);
  updateWordCount();
}
function updateSuggestions() {
  if(activeTarget==='translation' && !translationBackdrop.hidden){ suggestionBar.innerHTML='<div class="suggestion-item primary">TRANSLATE</div><div class="divider"></div><div class="suggestion-item">OFFLINE</div>'; return; }
  const pos=editor.selectionStart ?? editor.value.length; const before=editor.value.slice(0,pos); const wordMatch=before.match(/([a-zA-Z']+)$/); let suggestions=[];
  if(wordMatch){
    const prefix=wordMatch[1], low=prefix.toLowerCase(), capitalized=prefix[0]===prefix[0].toUpperCase();
    if(AUTO_CORRECT[low]) suggestions.push(AUTO_CORRECT[low]);
    const matches=Array.from(new Set([...DICTIONARY,...sessionLearnedWords])).filter(w=>w.startsWith(low)&&w!==low).sort((a,b)=>a.length-b.length);
    for(const word of matches){const shown=capitalized?word[0].toUpperCase()+word.slice(1):word;if(!suggestions.includes(shown))suggestions.push(shown);if(suggestions.length>=3)break;}
    if(!suggestions.includes(prefix))suggestions.unshift(prefix); suggestions=suggestions.slice(0,3);
  } else {
    const previous=before.trim().split(/\s+/); const last=(previous.at(-1)||'').replace(/[^\p{L}\p{N}']/gu,'').toLowerCase();
    suggestions=(NEXT_WORD_MAP[last]||['I','The','And']).slice(0,3);
    if(shiftState>0) suggestions=suggestions.map(word=>word[0].toUpperCase()+word.slice(1));
  }
  renderSuggestions(suggestions,!!wordMatch);
}
function renderSuggestions(words, replacing) {
  suggestionBar.innerHTML='';
  words.forEach((word,index)=>{
    if(index) {const line=document.createElement('span');line.className='divider';suggestionBar.appendChild(line);}
    const item=document.createElement('button');item.type='button';item.className='suggestion-item'+(index===0?' primary':'');item.textContent=word;
    item.addEventListener('pointerdown',event=>{event.preventDefault();playClickSound();acceptSuggestion(word,replacing);});suggestionBar.appendChild(item);
  });
}
function acceptSuggestion(word,replacing) {
  const target=activeEditor(),pos=target.selectionStart ?? target.value.length,before=target.value.slice(0,pos),after=target.value.slice(pos);
  DICTIONARY.add(word.toLowerCase());
  if(replacing){const match=before.match(/([a-zA-Z']+)$/);if(match){const old=match[1];const head=before.slice(0,-old.length)+word+' ';target.value=head+after;target.setSelectionRange(head.length,head.length);if(isImeMode()&&activeTarget==='editor')window.GhostTypeBridge?.replaceBeforeCursor(Array.from(old).length,word+' ');}else insertText(word+' ');}
  else {const addSpace=before.length>0&&!/\s$/.test(before);const insertion=(addSpace?' ':'')+word+' ';target.value=before+insertion+after;const cursor=before.length+insertion.length;target.setSelectionRange(cursor,cursor);if(isImeMode()&&activeTarget==='editor')window.GhostTypeBridge?.commitText(insertion);}
  if(shiftState===1){shiftState=0;renderKeyboard();}updateSuggestions();updateWordCount();
}
function updateWordCount(){const count=editor.value.trim().split(/\s+/).filter(Boolean).length;wordCountEl.textContent=String(count);}
function moveCaret(direction) {
  if(isImeMode() && activeTarget==='editor'){window.GhostTypeBridge?.moveCursor(direction,cursorMode==='word');return;}
  const target=activeEditor();let pos=target.selectionStart ?? target.value.length;
  if(target.selectionStart!==target.selectionEnd) pos=direction<0?target.selectionStart:target.selectionEnd;
  if(cursorMode==='character'){
    if(direction<0){const prev=Array.from(target.value.slice(0,pos));prev.pop();pos=prev.join('').length;}
    else {const next=Array.from(target.value.slice(pos))[0];if(next)pos+=next.length;}
  } else if(direction<0){const head=target.value.slice(0,pos);const stripped=head.replace(/\s+$/u,'');const wordStart=stripped.search(/[\p{L}\p{N}_]+$/u);pos=wordStart>=0?wordStart:Math.max(0,stripped.length-1);}
  else {const tail=target.value.slice(pos);const match=tail.match(/^\s*[\p{L}\p{N}_]+/u);pos+=match?match[0].length:Math.min(1,tail.length);}
  pos=Math.max(0,Math.min(target.value.length,pos));target.focus();target.setSelectionRange(pos,pos);updateSuggestions();
}
function deleteWholeWord(){
  if(isImeMode()&&activeTarget==='editor'){window.GhostTypeBridge?.deleteWholeWord();return;}
  const target=activeEditor(),pos=target.selectionStart ?? target.value.length;if(pos<=0)return;
  const before=target.value.slice(0,pos);const match=before.match(/\s*[\p{L}\p{N}_]+\s*$/u);const count=match?match[0].length:1;
  target.value=before.slice(0,-count)+target.value.slice(pos);target.setSelectionRange(pos-count,pos-count);updateSuggestions();updateWordCount();
}
function openModal(id){document.getElementById(id).hidden=false;}
function closeModal(id){document.getElementById(id).hidden=true;if(id==='translationBackdrop'){activeTarget='editor';editor.focus();updateSuggestions();}}
function setEmojiOpen(open){emojiOpen=open;emojiGrid.classList.toggle('open',open);renderKeyboard();}
function showVoiceStatus(message){toast(message);const voice=document.getElementById('voiceBtn');if(voice)voice.setAttribute('title',message);}

function mapWordsPreservingPunctuation(text,dictionary){
  return text.split(/(\s+)/u).map(part=>{
    if(!part || /^\s+$/u.test(part))return part;
    const found=part.match(/^([^\p{L}\p{N}]*)([\p{L}\p{N}'’]+)([^\p{L}\p{N}]*)$/u);if(!found)return part;
    const [,left,core,right]=found;const translated=dictionary[core.toLowerCase()];if(!translated)return part;
    const keepUpper=core===core.toUpperCase()&&core.length>1;const title=core[0]===core[0].toUpperCase();
    let result=translated;if(keepUpper)result=translated.toUpperCase();else if(title)result=translated.charAt(0).toUpperCase()+translated.slice(1);
    return left+result+right;
  }).join('');
}
function translateOffline(text,from=document.getElementById('sourceLanguage').value,to=document.getElementById('targetLanguage').value){
  const input=(text??translationInput.value).trim();if(!input)return {text:'',status:'Type a phrase to translate.'};if(from===to)return {text:input,status:'Source and target are the same.'};
  const normalized=input.toLowerCase().replace(/[.!?]+$/,'');
  let result=null;
  if(from==='en'&&to==='hi')result=EN_HI_PHRASES[normalized]||mapWordsPreservingPunctuation(input,EN_HI);
  else if(from==='hi'&&to==='en')result=HI_PHRASES[normalized]||mapWordsPreservingPunctuation(input,HI_EN);
  else if(from==='en'&&to==='hinglish')result=EN_ROMAN_PHRASES[normalized]||mapWordsPreservingPunctuation(input,EN_ROMAN);
  else if(from==='hinglish'&&to==='en')result=ROMAN_PHRASES[normalized]||mapWordsPreservingPunctuation(input,HINGLISH_EN);
  else if(from==='hi'&&to==='hinglish')result=mapWordsPreservingPunctuation(input,HI_TO_ROMAN);
  else if(from==='hinglish'&&to==='hi')result=mapWordsPreservingPunctuation(input,ROMAN_HI);
  if(!result)result=input;
  return {text:result,status:'Offline dictionary helper · unknown words are left unchanged · no network used'};
}
function translateOfflineAndShow(){
  const result=translateOffline();document.getElementById('translationOutput').textContent=result.text||'No translation available.';document.getElementById('translationStatus').textContent=result.status;
}
function updateTranslationPreview(){if(!translationBackdrop.hidden)translateOfflineAndShow();}
function acceptVoiceText(text){if(!text)return;insertText(text);showVoiceStatus('Voice text inserted on-device');updateSuggestions();}
window.ghostTypeAcceptVoiceText=acceptVoiceText;
window.ghostTypeVoiceStatus=showVoiceStatus;

// Toolbar and settings controls.
soundBtn.addEventListener('click',()=>{soundEnabled=!soundEnabled;soundBtn.textContent=soundEnabled?'Sound: ON':'Sound: OFF';});
document.getElementById('learnBtn').addEventListener('click',()=>{const words=editor.value.toLowerCase().match(/[\p{L}']{2,}/gu)||[];words.forEach(word=>sessionLearnedWords.add(word));toast(`Learned ${words.length} words for this session only`);});
document.getElementById('copyBtn').addEventListener('click',async()=>{try{if(window.GhostTypeBridge?.copyText)window.GhostTypeBridge.copyText(editor.value);else await navigator.clipboard.writeText(editor.value);toast('Copied to clipboard');}catch(_){toast('Clipboard unavailable');}});
document.getElementById('clearBtn').addEventListener('click',()=>{editor.value='';if(isImeMode())window.GhostTypeBridge?.clearText();shiftState=1;renderKeyboard();updateSuggestions();updateWordCount();toast('Session text cleared');});
editor.addEventListener('focus',()=>{activeTarget='editor';});
editor.addEventListener('click',()=>{activeTarget='editor';checkAutoCapitalize();updateSuggestions();});
editor.addEventListener('keyup',()=>{updateSuggestions();updateWordCount();});

document.getElementById('settingsBtn').addEventListener('click',()=>openModal('settingsBackdrop'));
document.getElementById('setupBtn').addEventListener('click',()=>{if(window.GhostTypeBridge?.openImeSettings)window.GhostTypeBridge.openImeSettings();else toast('Enable GhostType in Android keyboard settings');});
document.getElementById('quickSetupBtn').addEventListener('click',()=>{if(window.GhostTypeBridge?.showImePicker)window.GhostTypeBridge.showImePicker();else toast('Use Android keyboard settings to select GhostType');});
document.getElementById('quickSettingsBtn').addEventListener('click',()=>openModal('settingsBackdrop'));
document.getElementById('privacyIndicator')?.addEventListener('click',()=>openModal('settingsBackdrop'));
document.getElementById('translateBtn').addEventListener('click',()=>{activeTarget='translation';openModal('translationBackdrop');translationInput.focus();updateSuggestions();});
document.getElementById('quickTranslateBtn').addEventListener('click',()=>{activeTarget='translation';openModal('translationBackdrop');translationInput.focus();updateSuggestions();});
document.getElementById('voiceBtn').addEventListener('click',()=>startVoice());
document.getElementById('quickVoiceBtn').addEventListener('click',()=>startVoice());
function startVoice(){const selected=document.getElementById('sourceLanguage').value;const language=selected==='hi'?'hi-IN':'en-IN'; if(window.GhostTypeBridge?.startVoice)window.GhostTypeBridge.startVoice(language);else showVoiceStatus('Offline voice is available on supported Android devices');}
document.getElementById('micPermissionBtn').addEventListener('click',()=>{if(window.GhostTypeBridge?.requestMicrophone)window.GhostTypeBridge.requestMicrophone();else toast('Open this screen in the Android app to grant microphone permission');});
document.getElementById('emojiSize').addEventListener('input',event=>{document.documentElement.style.setProperty('--emoji-size',`${event.target.value}px`);document.getElementById('emojiSizeValue').textContent=`${event.target.value} px`;});
document.getElementById('emojiFloat').addEventListener('change',event=>{emojiGrid.classList.toggle('floating',event.target.checked);if(event.target.checked)setEmojiOpen(true);});
document.getElementById('oneHand').addEventListener('change',event=>{document.body.classList.remove('one-hand-left','one-hand-right');if(event.target.value==='left')document.body.classList.add('one-hand-left');if(event.target.value==='right')document.body.classList.add('one-hand-right');});
document.getElementById('brightness').addEventListener('input',event=>{const value=Number(event.target.value)/100;document.documentElement.style.setProperty('--keyboard-brightness',value);document.getElementById('brightnessValue').textContent=`${event.target.value}%`;});
document.getElementById('sensitivity').addEventListener('input',event=>{mousepadSensitivity=Number(event.target.value)/100;document.getElementById('sensitivityValue').textContent=`${mousepadSensitivity.toFixed(1)}×`;});
document.getElementById('cursorMode').addEventListener('change',event=>{cursorMode=event.target.value;updatePadMode();});
document.getElementById('padModeBtn').addEventListener('click',()=>{cursorMode=cursorMode==='word'?'character':'word';document.getElementById('cursorMode').value=cursorMode;updatePadMode();});
function updatePadMode(){const text=cursorMode==='word'?'WORD':'CHAR';document.getElementById('padModeBtn').textContent=text;document.getElementById('padLabel').textContent=`VR MOUSEPAD · ${text} MODE`;}
document.getElementById('deleteWordBtn').addEventListener('click',deleteWholeWord);
document.getElementById('loveSymbol').addEventListener('pointerdown',event=>event.stopPropagation());
document.getElementById('loveSymbol').addEventListener('click',()=>{playClickSound();insertText('愛');updateSuggestions();});
document.getElementById('settingsBackdrop').addEventListener('click',event=>{if(event.target===settingsBackdrop)closeModal('settingsBackdrop');});
document.getElementById('translationBackdrop').addEventListener('click',event=>{if(event.target===translationBackdrop)closeModal('translationBackdrop');});
document.querySelectorAll('[data-close]').forEach(button=>button.addEventListener('click',()=>closeModal(button.dataset.close)));
translationInput.addEventListener('focus',()=>{activeTarget='translation';updateSuggestions();});
translationInput.addEventListener('input',updateTranslationPreview);
document.getElementById('translateNow').addEventListener('click',translateOfflineAndShow);
document.getElementById('swapLanguages').addEventListener('click',()=>{const from=document.getElementById('sourceLanguage'),to=document.getElementById('targetLanguage');const old=from.value;from.value=to.value;to.value=old;updateTranslationPreview();});
document.getElementById('insertTranslation').addEventListener('click',()=>{const result=document.getElementById('translationOutput').textContent;if(!result||result==='Translation appears here.'||result==='No translation available.')return;activeTarget='editor';closeModal('translationBackdrop');insertText(result+' ');updateSuggestions();});
document.getElementById('clearTranslation').addEventListener('click',()=>{translationInput.value='';document.getElementById('translationOutput').textContent='Translation appears here.';updateTranslationPreview();});

// Mousepad: horizontal drags move by word or character, vertical drags move lines.
const mousepad=document.getElementById('mousepad');
mousepad.addEventListener('pointerdown',event=>{if(event.target.closest('button'))return;padLastX=event.clientX;padLastY=event.clientY;padCarryX=0;padCarryY=0;padDragged=false;mousepad.setPointerCapture?.(event.pointerId);});
mousepad.addEventListener('pointermove',event=>{if(!mousepad.hasPointerCapture?.(event.pointerId))return;const dx=event.clientX-padLastX,dy=event.clientY-padLastY;padLastX=event.clientX;padLastY=event.clientY;padCarryX+=dx;padCarryY+=dy;if(Math.abs(dx)+Math.abs(dy)>4)padDragged=true;const threshold=Math.max(9,24/mousepadSensitivity);while(Math.abs(padCarryX)>=threshold){moveCaret(padCarryX>0?1:-1);padCarryX+=padCarryX>0?-threshold:threshold;}while(Math.abs(padCarryY)>=threshold*1.7){moveCaret(padCarryY>0?1:-1);padCarryY+=padCarryY>0?-threshold*1.7:threshold*1.7;}});
mousepad.addEventListener('pointerup',event=>{try{mousepad.releasePointerCapture(event.pointerId);}catch(_){}padCarryX=padCarryY=0;});
mousepad.addEventListener('pointercancel',()=>{padCarryX=padCarryY=0;});
// Boot with first-letter capitalization. No text, learned words, or settings are written to storage.
initEmojis();renderKeyboard();updateSuggestions();updateWordCount();updatePadMode();
