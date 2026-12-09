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
    notContributingRate: 'Sa ei tee praegu II&nbsp;sambasse sissemakseid.',
    fundSelectionWhenRestarted: 'Kui need taas algavad, lähevad need valitud fondi.',
    paymentRateWhenRestarted: (rate) => `Kui need taas algavad, maksad ${rate}% oma brutopalgast.`,
    oldRateUntilNewRate: (restart, oldRate, date, rate) =>
      `Alates ${restart} maksad ${oldRate}% oma brutopalgast ja alates ${date} ${rate}%.`,
    newRateFromRestart: (restart, rate) => `Alates ${restart} maksad II&nbsp;sambasse ${rate}% oma brutopalgast.`,
    paidOut: 'Pärast pensioniealist väljamakset sa II&nbsp;sambasse enam sissemakseid ei tee.',
    fundSelectionFromRestart: (restart) => `Alates ${restart} lähevad sinu sissemaksed valitud fondi.`,
    rejoinFrom: (date) => `II&nbsp;sambaga saad taasliituda alates ${date}.`,
    nextPayment: 'alates järgmisest maksest',
    savingWithTuleva: 'Kogud nüüd oma II&nbsp;sambasse',
    applicationFiled: 'Sinu II&nbsp;samba avaldus on esitatud.',
    transferTakesEffect: (date) => `osakute vahetus jõustub ${date}`,
  },
  en: {
    notContributing: 'You are not paying second pillar contributions at the moment.',
    notContributingRate: 'You are not paying II&nbsp;pillar contributions at the moment.',
    fundSelectionWhenRestarted: 'When they start again, they will go to the chosen fund.',
    paymentRateWhenRestarted: (rate) => `When they start again, you will pay ${rate}% of your gross salary.`,
    oldRateUntilNewRate: (restart, oldRate, date, rate) =>
      `From ${restart}, you will pay ${oldRate}% of your gross salary, and from ${date}, ${rate}%.`,
    newRateFromRestart: (restart, rate) => `From ${restart}, you will pay ${rate}% of your gross salary into the II&nbsp;pillar.`,
    paidOut: 'After a retirement-age payout, you no longer pay II&nbsp;pillar contributions.',
    fundSelectionFromRestart: (restart) => `From ${restart}, your contributions will go to the selected fund.`,
    rejoinFrom: (date) => `You can rejoin the second pillar from ${date}.`,
    nextPayment: 'starting from the next payment',
    savingWithTuleva: 'You are now saving in your second pillar',
    applicationFiled: 'Your second pillar application has been submitted.',
    transferTakesEffect: (date) => `exchange of your existing fund units takes effect on&nbsp;${date}`,
  },
};

const text = (html) => html.replace(/<\/?strong>/g, '').replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ');

const load = (name) => {
  const html = readFileSync(join(root, 'dist', `${name}.html`), 'utf8');
  const variants = Object.entries(JSON.parse(readFileSync(join(root, 'fixtures', `${name}.json`), 'utf8')).variants);
  return { variants, rendered: (vars) => text(renderMergeLanguage(html, vars)) };
};

const rejoinsAhead = (vars) => Boolean(vars.notContributing && vars.rejoinPossibleFrom);
const leaverCase = (vars) =>
  !vars.notContributing
    ? 'contributing'
    : vars.contributionsCannotRestart
      ? 'paidOut'
      : vars.restartsBeforeNewPaymentRate
        ? 'restartsBeforeNewRate'
        : vars.contributionRestartDate
          ? 'restartsWithNewRate'
          : 'waiting';

for (const [language, says] of Object.entries(copy)) {
  const mandate = load(`second_pillar_mandate_${language}`);
  const paymentRate = load(`second_pillar_payment_rate_${language}`);

  test(`second_pillar_mandate_${language}: a saver who pays no contributions is told the selection waits for contributions to restart, never that the next payment goes to the fund`, () => {
    const selections = mandate.variants.filter(([, vars]) => vars.hasFundSelection);
    assert.ok(selections.some(([, vars]) => vars.notContributing && !vars.rejoinPossibleFrom && !vars.hasFundTransfer));
    for (const [variant, vars] of selections) {
      const rendered = mandate.rendered(vars);
      const stopped = Boolean(vars.notContributing);
      const waiting = leaverCase(vars) === 'waiting';
      assert.equal(rendered.includes(says.notContributing), waiting, `variant "${variant}"`);
      assert.equal(rendered.includes(says.fundSelectionWhenRestarted), waiting, `variant "${variant}"`);
      assert.equal(rendered.includes(says.nextPayment), !stopped, `variant "${variant}"`);
    }
  });

  test(`second_pillar_mandate_${language}: a saver whose rejoin is pending is told the day contributions start going to the selected fund`, () => {
    const rejoining = mandate.variants.filter(([, vars]) => vars.hasFundSelection && vars.contributionRestartDate);
    assert.ok(rejoining.length > 0);
    for (const [variant, vars] of mandate.variants.filter(([, vars]) => vars.hasFundSelection)) {
      assert.equal(
        mandate.rendered(vars).includes(says.fundSelectionFromRestart(vars.contributionRestartDate)),
        ['restartsBeforeNewRate', 'restartsWithNewRate'].includes(leaverCase(vars)),
        `variant "${variant}"`,
      );
    }
  });

  test(`second_pillar_mandate_${language}: a saver who took a retirement-age payout is promised no contributions and no rejoin date`, () => {
    const paidOut = mandate.variants.filter(([, vars]) => leaverCase(vars) === 'paidOut');
    assert.ok(paidOut.some(([, vars]) => vars.hasFundTransfer));
    assert.ok(paidOut.some(([, vars]) => !vars.hasFundTransfer));
    for (const [variant, vars] of paidOut) {
      const rendered = mandate.rendered(vars);
      assert.equal(rendered.includes(says.fundSelectionWhenRestarted), false, `variant "${variant}"`);
      assert.equal(rendered.includes(says.nextPayment), false, `variant "${variant}"`);
      assert.equal(rendered.includes(says.transferTakesEffect(vars.transferDate)), Boolean(vars.hasFundTransfer), `variant "${variant}"`);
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

  test(`second_pillar_payment_rate_${language}: each saver who pays no contributions gets the one sentence that fits when, if ever, they pay the new rate`, () => {
    assert.deepEqual(
      new Set(paymentRate.variants.map(([, vars]) => leaverCase(vars))),
      new Set(['contributing', 'waiting', 'restartsBeforeNewRate', 'restartsWithNewRate', 'paidOut']),
    );
    for (const [variant, vars] of paymentRate.variants) {
      const rendered = paymentRate.rendered(vars);
      const sentences = {
        waiting: says.notContributingRate + ' ' + says.paymentRateWhenRestarted(vars.newPaymentRate),
        restartsBeforeNewRate: says.oldRateUntilNewRate(
          vars.contributionRestartDate,
          vars.oldPaymentRate,
          vars.paymentRateFulfillmentDate,
          vars.newPaymentRate,
        ),
        restartsWithNewRate: says.newRateFromRestart(vars.contributionRestartDate, vars.newPaymentRate),
        paidOut: says.paidOut,
      };
      for (const [leaver, sentence] of Object.entries(sentences)) {
        assert.equal(rendered.includes(sentence), leaver === leaverCase(vars), `variant "${variant}": ${leaver}`);
      }
    }
  });

  test(`second_pillar_payment_rate_${language}: names the day the new rate applies only when someone pays it from then`, () => {
    for (const [variant, vars] of paymentRate.variants) {
      const rateChanges = Boolean(vars.increased || vars.decreased);
      const paysFromThen = leaverCase(vars) === 'contributing' ? rateChanges : leaverCase(vars) === 'restartsBeforeNewRate';
      assert.equal(paymentRate.rendered(vars).includes(vars.paymentRateFulfillmentDate), paysFromThen, `variant "${variant}"`);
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
