import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { renderMergeLanguage } from './merge-language.mjs';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');

const copy = {
  et: {
    notContributing: 'Sa ei tee praegu II&nbsp;sambasse sissemakseid.',
    fundSelectionWhenRestarted: 'Kui need taas algavad, lähevad need valitud fondi.',
    paymentRateWhenRestarted: (rate, date) => `Kui need taas algavad, maksad ${rate}% oma brutopalgast alates ${date}`,
    rejoinFrom: (date) => `II&nbsp;sambaga saad taasliituda alates ${date}.`,
    nextPayment: 'alates järgmisest maksest',
    savingWithTuleva: 'Kogud nüüd oma II&nbsp;sambasse',
    applicationFiled: 'Sinu II&nbsp;samba avaldus on esitatud.',
    transferTakesEffect: (date) => `osakute vahetus jõustub ${date}`,
  },
  en: {
    notContributing: 'You are not paying second pillar contributions at the moment.',
    fundSelectionWhenRestarted: 'When they start again, they will go to the chosen fund.',
    paymentRateWhenRestarted: (rate, date) => `When they start again, you will pay ${rate}% of your gross salary from ${date}`,
    rejoinFrom: (date) => `You can rejoin the second pillar from ${date}.`,
    nextPayment: 'starting from the next payment',
    savingWithTuleva: 'You are now saving in your second pillar',
    applicationFiled: 'Your second pillar application has been submitted.',
    transferTakesEffect: (date) => `exchange of your existing fund units takes effect on&nbsp;${date}`,
  },
};

const text = (html) => html.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ');

const load = (name) => {
  const html = readFileSync(join(root, 'dist', `${name}.html`), 'utf8');
  const variants = Object.entries(JSON.parse(readFileSync(join(root, 'fixtures', `${name}.json`), 'utf8')).variants);
  return { variants, rendered: (vars) => text(renderMergeLanguage(html, vars)) };
};

const rejoinsAhead = (vars) => Boolean(vars.notContributing && vars.rejoinPossibleFrom);

for (const [language, says] of Object.entries(copy)) {
  const mandate = load(`second_pillar_mandate_${language}`);
  const paymentRate = load(`second_pillar_payment_rate_${language}`);

  test(`second_pillar_mandate_${language}: a saver who pays no contributions is told the selection waits for contributions to restart, never that the next payment goes to the fund`, () => {
    const selections = mandate.variants.filter(([, vars]) => vars.hasFundSelection);
    assert.ok(selections.some(([, vars]) => vars.notContributing && !vars.rejoinPossibleFrom && !vars.hasFundTransfer));
    for (const [variant, vars] of selections) {
      const rendered = mandate.rendered(vars);
      const stopped = Boolean(vars.notContributing);
      assert.equal(rendered.includes(says.notContributing), stopped, `variant "${variant}"`);
      assert.equal(rendered.includes(says.fundSelectionWhenRestarted), stopped, `variant "${variant}"`);
      assert.equal(rendered.includes(says.nextPayment), !stopped, `variant "${variant}"`);
    }
  });

  test(`second_pillar_mandate_${language}: a saver who pays no contributions is not welcomed as saving with Tuleva`, () => {
    const stopped = mandate.variants.filter(([, vars]) => vars.notContributing);
    assert.ok(stopped.some(([, vars]) => vars.selectedTulevaFund));
    for (const [variant, vars] of stopped) {
      const rendered = mandate.rendered(vars);
      assert.equal(rendered.includes(says.savingWithTuleva), false, `variant "${variant}"`);
      assert.equal(rendered.includes(says.applicationFiled), true, `variant "${variant}"`);
    }
  });

  test(`second_pillar_mandate_${language}: a saver who pays no contributions still learns when the unit exchange takes effect`, () => {
    const stoppedTransfers = mandate.variants.filter(([, vars]) => vars.notContributing && vars.hasFundTransfer);
    assert.ok(stoppedTransfers.length > 0);
    for (const [variant, vars] of stoppedTransfers) {
      assert.ok(mandate.rendered(vars).includes(says.transferTakesEffect(vars.transferDate)), `variant "${variant}"`);
    }
  });

  test(`second_pillar_payment_rate_${language}: a saver who pays no contributions is told the rate applies from its effective date once contributions restart`, () => {
    assert.ok(paymentRate.variants.some(([, vars]) => vars.notContributing && !vars.rejoinPossibleFrom));
    for (const [variant, vars] of paymentRate.variants) {
      const rendered = paymentRate.rendered(vars);
      const stopped = Boolean(vars.notContributing);
      assert.equal(rendered.includes(says.notContributing), stopped, `variant "${variant}"`);
      assert.equal(
        rendered.includes(says.paymentRateWhenRestarted(vars.newPaymentRate, vars.paymentRateFulfillmentDate)),
        stopped,
        `variant "${variant}"`,
      );
      const rateChanges = Boolean(vars.increased || vars.decreased);
      assert.equal(rendered.includes(vars.paymentRateFulfillmentDate), stopped || rateChanges, `variant "${variant}"`);
    }
  });

  for (const template of [mandate, paymentRate]) {
    test(`${template === mandate ? 'second_pillar_mandate' : 'second_pillar_payment_rate'}_${language}: names the day a saver may rejoin only when it is still ahead`, () => {
      const filed = template === mandate ? template.variants.filter(([, vars]) => vars.hasFundSelection) : template.variants;
      assert.ok(filed.some(([, vars]) => rejoinsAhead(vars)));
      for (const [variant, vars] of filed) {
        const rendered = template.rendered(vars);
        assert.equal(rendered.includes(says.rejoinFrom(vars.rejoinPossibleFrom)), rejoinsAhead(vars), `variant "${variant}"`);
      }
    });
  }
}
