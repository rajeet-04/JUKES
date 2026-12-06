import { expect, test } from 'bun:test';
import { readdirSync, readFileSync } from 'node:fs';
import { analyzeV2, validateLayoutV2 } from './v2';

// Shared with the Kotlin v2 decoder test (same format as test/fixtures/layouts, plus per-node lists).
const DIR = new URL('../../test/fixtures/layouts-v2/', import.meta.url).pathname;
const names = readdirSync(DIR).filter((f) => f.endsWith('.json') && !f.endsWith('.expect.json')).map((f) => f.slice(0, -5));

test('v2 corpus is present', () => expect(names.length).toBeGreaterThanOrEqual(8));

test('authoring names every card-rule and placement drop', () => {
    const errs = validateLayoutV2(JSON.parse(readFileSync(`${DIR}card-rules.json`, 'utf8'))).join('\n');
    for (const why of ['no text', 'more than 1 pill button', 'more than 2 images', 'more than 12 children', 'deeper than 4 levels', 'surface below the root', 'chip only inside a shelf', 'wide_card only inside a shelf', 'display is reserved for the Home greeting', 'shelf children must all be tile', 'shelf has fewer than 2 children', 'hero needs an image'])
        expect(errs).toContain(why);
});

for (const name of names) {
    test(`v2 corpus ${name}: node survival matches the sidecar`, () => {
        const exp = JSON.parse(readFileSync(`${DIR}${name}.expect.json`, 'utf8'));
        const got = analyzeV2(readFileSync(`${DIR}${name}.json`, 'utf8'), exp.app, new Date(exp.now).getTime());
        expect(got.rejected).toBe(exp.rejected);
        expect(got.surviving).toEqual(exp.surviving);
        expect(got.image_omitted).toEqual(exp.image_omitted);
        expect(got.style_dropped).toEqual(exp.style_dropped);
        expect(got.no_action).toEqual(exp.no_action);
    });
}

const read = (n: string) => JSON.parse(readFileSync(`${DIR}${n}.json`, 'utf8'));

test('authoring accepts the valid tree and the debug showcase', () => {
    expect(validateLayoutV2(read('valid-tree'))).toEqual([]);
    expect(validateLayoutV2(read('debug-showcase'))).toEqual([]);
});

test('authoring: source-bound shelves are fine with item tile or wide_card, and named errors otherwise', () => {
    const doc = read('source-shelf');
    const errs = validateLayoutV2(doc).join('\n');
    for (const why of ['unknown params.item hero', 'unknown params.item chip', 'unknown source ytm_moods', 'unknown source nope', 'exactly one of source or children']) expect(errs).toContain(why);
    expect(validateLayoutV2({ ...doc, sections: doc.sections.slice(0, 4) })).toEqual([]);
});

test('authoring rejects every flawed fixture', () => {
    for (const n of ['unknown-nested-type', 'too-deep', 'too-many-children', 'bad-token', 'bad-image-host', 'bad-action-tile', 'bad-nodes'])
        expect([n, validateLayoutV2(read(n)).length > 0]).toEqual([n, true]);
});

test('authoring: gated nodes are still checked, and min_app is required on new top-level types', () => {
    expect(validateLayoutV2(read('min-app-gated'))).toEqual([]);
    const doc = read('valid-tree');
    delete doc.sections[3].min_app; // spun_card
    expect(validateLayoutV2(doc).join()).toContain('needs min_app');
    const bad = read('min-app-gated');
    bad.sections[2].children[0].action = 'juke://teleport/x';
    expect(validateLayoutV2(bad).length).toBeGreaterThan(0);
});

test('authoring: envelope, raw hex and dp are named errors, total nodes <= 500, size <= 64 KiB', () => {
    const doc = read('valid-tree');
    expect(validateLayoutV2({ ...doc, v: 1 }).length).toBeGreaterThan(0);
    expect(validateLayoutV2({ ...doc, screen: 'x' }).length).toBeGreaterThan(0);
    const tokens = validateLayoutV2(read('bad-token')).join('\n');
    expect(tokens).toContain('#ff0000');
    expect(tokens).toContain('12dp');
    const many = { ...doc, sections: Array.from({ length: 40 }, (_, i) => ({ type: 'shelf', id: `b${i}`, min_app: 40, children: Array.from({ length: 13 }, (_, j) => ({ type: 'spacer', id: `s${j}` })) })) };
    expect(validateLayoutV2(many).join()).toContain('500 nodes');
    expect(analyzeV2(JSON.stringify(many), 40, Date.now()).rejected).toBe(true);
    const big = { ...doc, sections: [{ type: 'text_block', id: 'x', min_app: 40, data: { body: 'x'.repeat(500) }, style: {}, pad: 'x'.repeat(66000) }] };
    expect(analyzeV2(JSON.stringify(big), 40, Date.now()).rejected).toBe(true);
    expect(analyzeV2('{nope', 40, Date.now()).rejected).toBe(true);
});
