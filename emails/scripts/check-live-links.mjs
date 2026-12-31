// Opens every tuleva.ee page the emails link to and reports the ones that are gone.
// Not part of `npm test`: it depends on tuleva.ee being up, and a page can disappear
// months after the email that links to it was last changed. Run with `npm run check-links`.

import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { publishedTemplates, renderedVariants } from './links.mjs';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');

// Pages tuleva.ee sends to the home page on purpose, so the check does not cry wolf.
const SENT_HOME_ON_PURPOSE = new Set(['https://tuleva.ee/iii-sammas/', 'https://tuleva.ee/en/third-pillar/']);

const templatesByPage = new Map();
for (const name of publishedTemplates(root)) {
  for (const { links } of renderedVariants(root, name)) {
    for (const href of links) {
      if (!URL.canParse(href) || new URL(href).hostname !== 'tuleva.ee') continue;
      const page = new URL(href);
      page.search = '';
      const templates = templatesByPage.get(page.href) ?? new Set();
      templatesByPage.set(page.href, templates.add(name));
    }
  }
}

const problemWith = async (page) => {
  try {
    const response = await fetch(page, { redirect: 'follow', signal: AbortSignal.timeout(20000) });
    if (!response.ok) return `answers ${response.status}`;
    const isHomePage = (path) => /^\/(en\/?)?$/.test(path);
    if (
      isHomePage(new URL(response.url).pathname) &&
      !isHomePage(new URL(page).pathname) &&
      !SENT_HOME_ON_PURPOSE.has(page)
    ) {
      return 'sends the reader to the home page';
    }
    return null;
  } catch (error) {
    return `could not be opened: ${error.message}`;
  }
};

const problems = (
  await Promise.all(
    [...templatesByPage].map(async ([page, templates]) => {
      const problem = await problemWith(page);
      return problem && `${page} ${problem}, linked from ${[...templates].sort().join(', ')}`;
    }),
  )
).filter(Boolean);

console.log(`Checked ${templatesByPage.size} tuleva.ee pages.`);
problems.forEach((problem) => console.log(`  ${problem}`));
process.exitCode = problems.length ? 1 : 0;
