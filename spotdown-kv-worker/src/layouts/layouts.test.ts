import { expect, test } from 'bun:test';
import { readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { LAYOUTS } from './index';
import { survivingIds, validateLayout } from './validate';

// Shared with the Kotlin parser test: both assert the same expectations (spec 5.3).
export const FIXTURES = new URL('../../test/fixtures/layouts/', import.meta.url).pathname;
const names = readdirSync(FIXTURES)
    .filter((f) => f.endsWith('.json') && !f.endsWith('.expect.json') && !f.startsWith('bundled-'))
    .map((f) => f.slice(0, -5));

test('corpus is present', () => expect(names.length).toBeGreaterThanOrEqual(10));

for (const name of names) {
    test(`corpus ${name}: surviving sections match the sidecar`, () => {
        const text = readFileSync(`${FIXTURES}${name}.json`, 'utf8');
        const exp = JSON.parse(readFileSync(`${FIXTURES}${name}.expect.json`, 'utf8'));
        const got = survivingIds(text, exp.app, new Date(exp.now).getTime());
        expect(got === null).toBe(exp.rejected);
        expect(got ?? []).toEqual(exp.surviving);
    });
}

test('authoring rules accept the valid fixture', () => {
    expect(validateLayout(JSON.parse(readFileSync(`${FIXTURES}valid.json`, 'utf8')))).toEqual([]);
});

for (const bad of ['bad-id', 'duplicate-id', 'unknown-type', 'unknown-source']) {
    test(`authoring rules reject ${bad}`, () => {
        expect(validateLayout(JSON.parse(readFileSync(`${FIXTURES}${bad}.json`, 'utf8'))).length).toBeGreaterThan(0);
    });
}

test('authoring rules: envelope, size, nodes, depth', () => {
    const ok = { v: 1, id: 'x', screen: 'home', sections: [{ type: 'auto', id: 'a', source: 'radio_page:0' }] };
    expect(validateLayout(ok)).toEqual([]);
    expect(validateLayout(null).length).toBeGreaterThan(0);
    expect(validateLayout({ ...ok, v: 2 }).length).toBeGreaterThan(0);
    expect(validateLayout({ ...ok, screen: 'other' }).length).toBeGreaterThan(0);
    expect(validateLayout({ ...ok, id: 'Bad' }).length).toBeGreaterThan(0);
    const many = Array.from({ length: 41 }, (_, i) => ({ type: 'auto', id: `s${i}`, source: 'radio_page:0' }));
    expect(validateLayout({ ...ok, sections: many }).length).toBeGreaterThan(0);
    const big = [{ ...ok.sections[0], params: { note: 'x'.repeat(65 * 1024) } }];
    expect(validateLayout({ ...ok, sections: big }).length).toBeGreaterThan(0);
    const deep = [{ ...ok.sections[0], params: { a: { b: {} } } }];
    expect(validateLayout({ ...ok, sections: deep }).length).toBeGreaterThan(0); // params values must be scalars
    expect(validateLayout({ ...ok, sections: [{ ...ok.sections[0], title: 'x'.repeat(121) }] }).length).toBeGreaterThan(0);
    expect(validateLayout({ ...ok, sections: [{ ...ok.sections[0], min_items: 0 }] }).length).toBeGreaterThan(0);
    expect(validateLayout({ ...ok, sections: [{ ...ok.sections[0], start: 'tomorrow' }] }).length).toBeGreaterThan(0);
});

// Bundled layouts: valid, keyed by their id, and exported for the app's parse test. UPDATE=1 bun test rewrites the export.
for (const [key, layout] of Object.entries(LAYOUTS)) {
    test(`bundled ${key}: valid, key equals id, export is current`, () => {
        expect(key).not.toBe('default');
        expect(layout.id).toBe(key);
        expect(validateLayout(layout)).toEqual([]);
        expect(survivingIds(JSON.stringify(layout), 36, Date.now())).toEqual(layout.sections.map((s) => s.id));
        const file = `${FIXTURES}bundled-${key}.json`;
        const json = JSON.stringify(layout, null, 2) + '\n';
        if (process.env.UPDATE) writeFileSync(file, json);
        expect(readFileSync(file, 'utf8')).toBe(json);
    });
}

test('releases-first puts releases and trending ahead of radio_1', () => {
    const ids = LAYOUTS['releases-first'].sections.map((s) => s.id);
    expect(ids.indexOf('releases')).toBeLessThan(ids.indexOf('radio_1'));
    expect(ids.indexOf('trending')).toBeLessThan(ids.indexOf('radio_1'));
});

const banner = (over: Record<string, unknown> = {}) => ({
    v: 1, id: 'b', screen: 'home',
    sections: [{ type: 'banner', id: 'promo', min_app: 40, data: { title: 'T', button: 'Open' }, action: 'juke://screen/spun', ...over }],
});

test('authoring rules: banner', () => {
    expect(validateLayout(banner())).toEqual([]);
    expect(validateLayout(banner({ min_app: undefined })).length).toBeGreaterThan(0); // newer than v1 needs min_app
    expect(validateLayout(banner({ data: undefined })).length).toBeGreaterThan(0);
    expect(validateLayout(banner({ data: { body: 'x' } })).length).toBeGreaterThan(0);
    expect(validateLayout(banner({ data: { title: 'T', image: 'https://evil.example/x.png' } })).length).toBeGreaterThan(0);
    expect(validateLayout(banner({ data: { title: 'T', image: 'http://i.ytimg.com/x.png' } })).length).toBeGreaterThan(0);
    expect(validateLayout(banner({ data: { title: 'T', image: 'https://i.scdn.co/x.png' } }))).toEqual([]);
    expect(validateLayout(banner({ action: undefined }))).toEqual([]); // action is optional
    expect(validateLayout(banner({ action: 'https://x' })).length).toBeGreaterThan(0);
    expect(validateLayout(banner({ action: 'juke://teleport/mars' })).length).toBeGreaterThan(0); // client tolerates, authors may not ship it
    expect(validateLayout(banner({ action: 'juke://screen/nowhere' })).length).toBeGreaterThan(0);
    expect(validateLayout(banner({ action: 'juke://url?u=https%3A%2F%2Fevil.example%2F' })).length).toBeGreaterThan(0);
});

test('authoring rules: every action verb of spec section 4', () => {
    const ok = [
        'juke://play/dQw4w9WgXcQ?t=Song&a=Artist', 'juke://queue/dQw4w9WgXcQ', 'juke://album/4aawyAB9vmqN3uQ7FjRGTy', 'juke://artist/0TnOYISbd1XYRBk9myaseg',
        'juke://mix?seed=dQw4w9WgXcQ&title=Chill', 'juke://mood/Chill', 'juke://screen/home', 'juke://screen/spun',
        'juke://url?u=https%3A%2F%2Fgithub.com%2Fx', 'juke://url?u=https%3A%2F%2Fj.rajeet.in%2Fp%2Fabc', 'juke://p/abcdefghij', 'juke://j/ABC234',
    ];
    for (const action of ok) expect([action, validateLayout(banner({ action }))]).toEqual([action, []]);
    for (const action of ['juke://play', 'juke://mix', 'juke://mix?title=x', 'juke://url', 'juke://url?u=http%3A%2F%2Fgithub.com', 'juke://', 'juke://play/abc123', 'juke://album/nope', 'juke://mix?seed=x', 'juke://p/short', 'juke://j/ABC10I', 'juke://url?u=https%3A%2F%2Fgithub.com%40evil.example%2F', 'juke://play/' + 'a'.repeat(1000)])
        expect(validateLayout(banner({ action })).length).toBeGreaterThan(0);
});
