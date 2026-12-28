import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { renderMergeLanguage } from './merge-language.mjs';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');

const copy = {
  et: {
    pitch: 'Alustasid kogumist Tuleva madalate tasudega III&nbsp;samba fondis.',
    feesLink: 'href="https://pension.tuleva.ee/2nd-pillar-fees?utm_content=nudge_second_pillar"',
  },
  en: {
    pitch: 'You have started saving in Tuleva’s third pillar fund',
    feesLink:
      'href="https://pension.tuleva.ee/2nd-pillar-fees?language=en&utm_content=nudge_second_pillar"',
  },
};

const text = (html) => html.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ');
const occurrences = (html, needle) => html.split(needle).length - 1;

for (const [language, words] of Object.entries(copy)) {
  const name = `third_pillar_suggest_second_${language}`;
  const html = () => readFileSync(join(root, 'dist', `${name}.html`), 'utf8');

  test(`${name}: makes the whole pitch, with one button to the fee comparison`, () => {
    const rendered = renderMergeLanguage(html(), { FNAME: 'Mari' });
    assert.ok(text(rendered).includes(words.pitch), 'missing the pitch');
    assert.equal(occurrences(rendered, words.feesLink), 1);
    assert.ok(!rendered.includes('pension.tuleva.ee/login'), 'must not send the saver to the login page');
  });
}
