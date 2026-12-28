import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { renderMergeLanguage } from './merge-language.mjs';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');

const secondPillar = {
  et: /(?<!I)II&nbsp;samba|(?<!I)II&nbsp;samma/,
  en: /second pillar/i,
};

const text = (html) => html.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ');

for (const language of Object.keys(secondPillar)) {
  const name = `third_pillar_payment_success_mandate_${language}`;
  const html = () => readFileSync(join(root, 'dist', `${name}.html`), 'utf8');

  for (const gift of [false, true]) {
    test(`${name}: confirms the ${gift ? 'gift' : 'payment'}, and suggests nothing`, () => {
      const rendered = renderMergeLanguage(html(), {
        FNAME: 'Mari',
        gift,
        recipientPersonalCode: '38888888888',
        suggestSecondPillar: true,
        hasFeeComparison: true,
        suggestSavingsFund: true,
        suggestSavingsFundRecurringPayment: true,
        suggestMembership: true,
        suggestSecondPillarStart: true,
      });
      assert.equal(rendered.includes('38888888888'), gift);
      assert.doesNotMatch(rendered, /utm_content=nudge_/);
      assert.doesNotMatch(text(rendered), secondPillar[language]);
    });
  }
}
