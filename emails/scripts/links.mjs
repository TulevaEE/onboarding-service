import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { renderMergeLanguage } from './merge-language.mjs';

export const linksIn = (html) =>
  [...html.matchAll(/<a\b[^>]*\bhref="([^"]*)"/g)].map((match) => match[1].replaceAll('&amp;', '&'));

export const publishedTemplates = (root) =>
  Object.keys(JSON.parse(readFileSync(join(root, 'manifest.json'), 'utf8')).templates);

export const renderedVariants = (root, name) => {
  const html = readFileSync(join(root, 'dist', `${name}.html`), 'utf8');
  const fixture = JSON.parse(readFileSync(join(root, 'fixtures', `${name}.json`), 'utf8'));
  return Object.entries(fixture.variants).map(([variant, vars]) => ({
    variant,
    links: linksIn(renderMergeLanguage(html, vars)),
  }));
};
