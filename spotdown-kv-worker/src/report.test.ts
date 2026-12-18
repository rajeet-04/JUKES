import { expect, test } from 'bun:test';
import { scrub } from './report';

test('scrub hides tokens, keys in urls and emails', () => {
    expect(scrub('Authorization: Bearer abcdefghijklmnop12345')).not.toContain('abcdefghijklmnop12345');
    expect(scrub('GET /x?access_token=abc123secret&a=1')).toBe('GET /x?access_token=[redacted]&a=1');
    expect(scrub('mail me at a.b@example.com')).toBe('mail me at [email]');
    expect(scrub('plain line with nothing secret')).toBe('plain line with nothing secret');
});

// createReport with a stub DB and a captured GitHub call
async function file(payload: object) {
    const issues: any[] = [];
    const inserts: any[][] = [];
    const realFetch = globalThis.fetch;
    globalThis.fetch = (async (_url: any, init: any) => {
        issues.push(JSON.parse(init.body));
        return Response.json({ number: 7 });
    }) as any;
    const db = { prepare: (sql: string) => ({
        bind: (...args: any[]) => ({
            first: async () => ({ n: 0 }),
            run: async () => { if (sql.startsWith('INSERT')) inserts.push(args); },
        }),
    }) };
    try {
        const { createReport } = await import('./report');
        const res = await createReport(new Request('https://x/report', { method: 'POST', headers: { 'X-App-Secret': 's' }, body: JSON.stringify(payload) }), { APP_SECRET: 's', GITHUB_TOKEN: 't', DB: db } as any);
        return { res, issues, inserts };
    } finally { globalThis.fetch = realFetch; }
}

test('a feature request is titled and labelled as one and keeps no logs', async () => {
    const { res, issues, inserts } = await file({ installId: 'abcdef123456', description: 'Add a sleep timer', app: { version: '1' }, logs: 'secret log', kind: 'feature' });
    const out: any = await res.json();
    expect(out.issue).toBe(7);
    expect(out.id).toMatch(/^[0-9a-f]{16}$/); // the app keeps it to match a later reply
    expect(issues[0].title).toBe('[Feature] Add a sleep timer');
    expect(issues[0].labels).toEqual(['feature-request']);
    expect(issues[0].body).not.toContain('### Jam');
    expect(inserts[0][4]).toBe(''); // logs column
});

test('anything else is still a bug report with its logs', async () => {
    const { issues, inserts } = await file({ installId: 'abcdef123456', description: 'It crashed', app: {}, logs: 'line one' });
    expect(issues[0].title).toBe('[Report] It crashed');
    expect(issues[0].labels).toEqual(['user-report']);
    expect(inserts[0][4]).toBe('line one');
});

const JPEG_B64 = Buffer.from([0xff, 0xd8, 0xff, 0xe0, 1, 2, 3, 4]).toString('base64');

test('a JPEG screenshot is stored privately and only mentioned on the issue', async () => {
    const { res, issues, inserts } = await file({ installId: 'abcdef123456', description: 'Looks wrong', app: {}, logs: '', kind: 'feature', image: JPEG_B64 });
    expect(res.status).toBe(200);
    expect(issues[0].body).toContain('Screenshot attached (private)');
    expect(issues[0].body).not.toContain(JPEG_B64);
    expect(inserts.length).toBe(2);
    expect(inserts[1][2]).toBeGreaterThan(0); // created_at of the report_images row
    expect(inserts[1][1].byteLength).toBe(8);
});

test('anything that is not a small JPEG is refused before an issue is filed', async () => {
    for (const image of [Buffer.from('not a jpeg at all').toString('base64'), '!!!', 'A'.repeat(900_000)]) {
        const { res, issues } = await file({ installId: 'abcdef123456', description: 'x', app: {}, image });
        expect([400, 413]).toContain(res.status);
        expect(issues.length).toBe(0);
    }
});
