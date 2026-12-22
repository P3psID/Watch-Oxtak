import { createServer } from 'node:http';
import { Readable } from 'node:stream';
import { pipeline } from 'node:stream/promises';

const apiKey = process.env.XAI_API_KEY?.trim();
const port = Number(process.env.WATCHAI_GROK_PORT ?? 8765);
const textModel = process.env.WATCHAI_GROK_TEXT_MODEL ?? 'grok-4.3';
const grokApi = 'https://api.x.ai/v1';
const maxAudioBytes = 24_000 * 2 * 30 + 44;

function json(response, status, body) {
    response.writeHead(status, {
        'Content-Type': 'application/json; charset=utf-8',
        'Cache-Control': 'no-store',
    });
    response.end(JSON.stringify(body));
}

async function readBody(request, maxBytes) {
    const chunks = [];
    let size = 0;
    for await (const chunk of request) {
        size += chunk.length;
        if (size > maxBytes) throw new HttpError(413, 'Enregistrement ou message trop long.');
        chunks.push(chunk);
    }
    return Buffer.concat(chunks);
}

class HttpError extends Error {
    constructor(status, message) {
        super(message);
        this.status = status;
    }
}

async function callGrok(path, body, response, timeout) {
    const abort = new AbortController();
    response.once('close', () => abort.abort());

    const headers = { Authorization: 'Bearer ' + apiKey };
    if (typeof body === 'string') headers['Content-Type'] = 'application/json';
    const upstream = await fetch(grokApi + path, {
        method: 'POST',
        headers,
        body,
        signal: AbortSignal.any([abort.signal, AbortSignal.timeout(timeout)]),
    });

    if (!upstream.ok) {
        await upstream.body?.cancel();
        throw new HttpError(502, 'Grok a renvoyé une erreur (' + upstream.status + ').');
    }
    return upstream;
}

const server = createServer(async (request, response) => {
    try {
        if (request.method === 'GET' && request.url === '/health') {
            json(response, 200, { configured: Boolean(apiKey) });
            return;
        }
        if (request.method !== 'POST' || !['/voice-token', '/transcribe', '/chat'].includes(request.url)) {
            json(response, 404, { error: 'Route inconnue.' });
            return;
        }
        if (!apiKey) {
            json(response, 503, { error: 'Clé API Grok absente sur le serveur de test.' });
            return;
        }

        if (request.url === '/voice-token') {
            const body = JSON.stringify({ expires_after: { seconds: 60 } });
            const upstream = await callGrok('/realtime/client_secrets', body, response, 12_000);
            const { value } = await upstream.json();
            if (typeof value !== 'string' || value.length === 0) {
                throw new HttpError(502, 'Jeton vocal indisponible.');
            }
            json(response, 200, { value });
            return;
        }

        if (request.url === '/transcribe') {
            const audio = await readBody(request, maxAudioBytes);
            if (audio.length <= 44 || audio.toString('ascii', 0, 4) !== 'RIFF' ||
                audio.toString('ascii', 8, 12) !== 'WAVE') {
                throw new HttpError(400, 'Enregistrement WAV manquant.');
            }
            const form = new FormData();
            form.set('file', new Blob([audio], { type: 'audio/wav' }), 'dictation.wav');
            form.set('format', 'true');
            const upstream = await callGrok('/stt', form, response, 30_000);
            const { text } = await upstream.json();
            json(response, 200, { text: typeof text === 'string' ? text : '' });
            return;
        }

        let body;
        try {
            body = JSON.parse(await readBody(request, 16_384));
        } catch (error) {
            if (error instanceof HttpError) throw error;
            throw new HttpError(400, 'Message JSON invalide.');
        }
        const message = typeof body?.text === 'string' ? body.text.trim() : '';
        if (!message || message.length > 2_000) {
            throw new HttpError(400, 'Le message doit contenir de 1 à 2 000 caractères.');
        }
        const upstream = await callGrok('/responses', JSON.stringify({
            model: textModel,
            input: message,
            instructions: 'Réponds brièvement, dans la langue du message. La réponse est lue sur une montre.',
            store: false,
            stream: true,
        }), response, 60_000);

        response.writeHead(200, {
            'Content-Type': 'text/event-stream; charset=utf-8',
            'Cache-Control': 'no-store',
        });
        await pipeline(Readable.fromWeb(upstream.body), response);
    } catch (error) {
        if (response.destroyed) return;
        if (response.headersSent) {
            response.destroy();
        } else if (error instanceof HttpError) {
            json(response, error.status, { error: error.message });
        } else {
            json(response, 502, { error: 'Connexion à Grok indisponible.' });
        }
    }
});

server.listen(port, '127.0.0.1', () => {
    console.log('WatchAI Voice, test local sur 127.0.0.1:' + port +
        ' (Grok API : ' + (apiKey ? 'configurée' : 'sans clé') + ').');
});
