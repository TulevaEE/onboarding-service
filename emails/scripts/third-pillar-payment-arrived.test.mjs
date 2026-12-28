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
    firstPillarDisclaimer: 'II&nbsp;sambasse makstud sotsiaalmaks vähendab veidi I&nbsp;sammast',
  },
  en: {
    alreadyHasAnAccount: 'You do not need to create a separate account with us, you already have one.',
    logInLink: 'href="https://pension.tuleva.ee/login?language=en&utm_content=nudge_log_in"',
    firstPillarDisclaimer: 'Social tax paid into the second pillar slightly reduces your first pillar',
  },
};

const text = (html) => html.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ');
const withoutAnAccount = { FNAME: 'Mari', paymentDate: '12.08.2026', hasTulevaUser: false };

for (const [language, words] of Object.entries(copy)) {
  const name = `third_pillar_payment_arrived_${language}`;
  const html = () => readFileSync(join(root, 'dist', `${name}.html`), 'utf8');

  test(`${name}: only asks a saver without an account to log in, even when their second pillar is elsewhere`, () => {
    const rendered = renderMergeLanguage(html(), {
      ...withoutAnAccount,
      suggestSecondPillar: true,
      anyPillarSuggestion: true,
    });
    assert.ok(text(rendered).includes(words.alreadyHasAnAccount), 'missing the existing account line');
    assert.ok(rendered.includes(words.logInLink), 'missing the log in button');
    assert.ok(!rendered.includes('nudge_second_pillar'), 'must not link to the fee comparison');
    assert.ok(!text(rendered).includes(words.firstPillarDisclaimer), 'must not carry the I pillar disclaimer');
  });
}
