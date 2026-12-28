import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { renderMergeLanguage } from './merge-language.mjs';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');

const copy = {
  et: {
    alreadyHasAnAccount: 'Sa ei pea Tulevas eraldi kontot looma, see on sul juba olemas.',
    logInLink: 'href="https://pension.tuleva.ee/login?utm_content=nudge_log_in"',
    secondPillar: /(?<!I)II&nbsp;samba|(?<!I)II&nbsp;samma/,
  },
  en: {
    alreadyHasAnAccount: 'You do not need to create a separate account with us, you already have one.',
    logInLink: 'href="https://pension.tuleva.ee/login?language=en&utm_content=nudge_log_in"',
    secondPillar: /second pillar/i,
  },
};

const text = (html) => html.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ');

for (const [language, words] of Object.entries(copy)) {
  const name = `third_pillar_payment_arrived_${language}`;
  const html = () => readFileSync(join(root, 'dist', `${name}.html`), 'utf8');

  test(`${name}: only asks to log in, and does not mention the second pillar or suggest anything else`, () => {
    const rendered = renderMergeLanguage(html(), {
      FNAME: 'Mari',
      paymentDate: '12.08.2026',
      suggestSecondPillar: true,
      hasFeeComparison: true,
      suggestSavingsFund: true,
      suggestMembership: true,
      suggestSecondPillarStart: true,
    });
    assert.ok(text(rendered).includes(words.alreadyHasAnAccount), 'missing the existing account line');
    assert.ok(rendered.includes(words.logInLink), 'missing the log in button');
    assert.deepEqual(rendered.match(/utm_content=nudge_\w+/g), ['utm_content=nudge_log_in']);
    assert.doesNotMatch(text(rendered), words.secondPillar);
  });
}
