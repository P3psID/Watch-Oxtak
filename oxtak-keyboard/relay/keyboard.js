const connection = document.getElementById('connection');
const statusMessage = document.getElementById('status');
const send = document.getElementById('send');
const entry = document.getElementById('entry');
const multiline = document.getElementById('multiline');
const label = document.getElementById('entry-label');
const form = document.getElementById('keyboard');
document.getElementById('disconnect').hidden = true;

const [id, token, encodedKey, kind] = location.hash.slice(1).split('.');
history.replaceState(null, '', location.pathname);

const fieldKinds = {
  TEXT: { label: 'Text', placeholder: 'Enter your text', inputMode: 'text' },
  MULTILINE: { label: 'Text', placeholder: 'Enter your text', inputMode: 'text' },
  EMAIL: { label: 'Email address', placeholder: 'Enter an email address', inputMode: 'email' },
  WEB_ADDRESS: { label: 'Web address', placeholder: 'Enter a web address', inputMode: 'url' },
  PASSWORD: { label: 'Password', placeholder: 'Enter your password', inputMode: 'text', masked: true },
  PIN: { label: 'PIN', placeholder: 'Enter your PIN', inputMode: 'numeric', masked: true },
};
const options = Object.hasOwn(fieldKinds, kind) ? fieldKinds[kind] : null;
const isMultiline = kind === 'MULTILINE';
const masked = options?.masked === true;
const field = isMultiline ? multiline : entry;
const encoder = new TextEncoder();
entry.hidden = isMultiline;
multiline.hidden = !isMultiline;
entry.type = masked ? 'password' : 'text';
field.inputMode = options?.inputMode ?? 'text';
field.placeholder = options?.placeholder ?? fieldKinds.TEXT.placeholder;
label.textContent = options?.label ?? fieldKinds.TEXT.label;
label.htmlFor = field.id;

function setConnected(connected, label) {
  connection.textContent = label;
  connection.dataset.linked = String(connected);
}

function fromBase64Url(value) {
  return Uint8Array.from(atob(value.replace(/-/g, '+').replace(/_/g, '/')), char => char.charCodeAt(0));
}

function toBase64Url(value) {
  return btoa(String.fromCharCode(...new Uint8Array(value)))
    .replace(/=+$/, '').replace(/\+/g, '-').replace(/\//g, '_');
}

let key = null;
let ready = false;
const validToken = value => typeof value === 'string' && /^[A-Za-z0-9_-]{22}$/.test(value);

async function request(method, body) {
  const headers = { Authorization: 'Bearer ' + token };
  if (body) headers['Content-Type'] = 'application/json';
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 5_000);
  try {
    return await fetch(relayOrigin + '/demo/sessions/' + id + '/phone', {
      method, headers, body, signal: controller.signal, cache: 'no-store', credentials: 'omit',
    });
  } finally {
    clearTimeout(timeout);
  }
}

form.addEventListener('submit', async event => {
  event.preventDefault();
  if (!ready || key === null) return;
  const text = field.value;
  const controlCharacters = isMultiline ? /[\x00-\x08\x0b-\x1f\x7f-\x9f]/ : /[\x00-\x1f\x7f-\x9f]/;
  if (!text.length || text.length > field.maxLength || controlCharacters.test(text)) {
    statusMessage.textContent = 'Check the length and characters in your entry.';
    return;
  }

  ready = false;
  field.disabled = true;
  send.disabled = true;
  statusMessage.textContent = 'Sending…';
  try {
    const iv = crypto.getRandomValues(new Uint8Array(12));
    const ciphertext = await crypto.subtle.encrypt(
      { name: 'AES-GCM', iv, additionalData: encoder.encode(id) },
      key,
      encoder.encode(text),
    );
    const result = await request('POST', JSON.stringify({ iv: toBase64Url(iv), ciphertext: toBase64Url(ciphertext) }));
    if (result.status === 409) {
      setConnected(false, 'Text already sent');
      statusMessage.textContent = 'Check the watch or scan a fresh QR code.';
      return;
    }
    if (!result.ok) throw new Error();
    field.value = '';
    setConnected(true, 'Text sent');
    statusMessage.textContent = 'Tap Confirm on your watch.';
  } catch {
    setConnected(false, 'Watch unavailable');
    statusMessage.textContent = 'Scan a new QR code to try again.';
  } finally {
    if (masked) field.value = '';
    key = null;
  }
});

async function connect() {
  if (!globalThis.crypto?.subtle || !validToken(id) || !validToken(token) || !validToken(encodedKey) ||
      !options || (masked && location.origin !== relayOrigin)) {
    setConnected(false, 'Scan the QR code from your watch');
    return;
  }
  try {
    key = await crypto.subtle.importKey('raw', fromBase64Url(encodedKey), 'AES-GCM', false, ['encrypt']);
    const result = await request('GET');
    if (!result.ok) throw new Error();
    ready = true;
    setConnected(true, 'Watch connected');
    field.disabled = false;
    send.disabled = false;
  } catch {
    key = null;
    setConnected(false, 'Watch unavailable');
    statusMessage.textContent = 'Keep the keyboard open and scan a fresh QR code.';
  }
}

connect();
