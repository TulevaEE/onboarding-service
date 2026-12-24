# Tuleva email templates

All email templates Tuleva sends through Mandrill, version-controlled. **This directory is the
source of truth**: templates are written in [MJML](https://mjml.io) under `src/`, compiled to
email-client-compatible HTML in `dist/`, and CI publishes changed templates to Mandrill when a
change reaches master. Do not edit templates in the Mandrill web editor — the next publish
overwrites those edits.

The shared design in `src/partials/` follows Taimar's Mailchimp base template "Tuleva UUS
põhi" (the "New campaign templates" folder in Mailchimp) — change design there once, never
per-template.

## Editing a template (also works great by just asking Claude Code)

1. Edit the template in `src/<name>.mjml` (shared design lives in `src/partials/`).
2. `npm run preview`
3. Open `preview/index.html` in your browser — every template, every content branch, both
   languages, rendered with the sample data from `fixtures/`.
4. Commit `src/` and `fixtures/` — `dist/` is build output and stays out of git.
5. Open a PR. When it merges to master, CI rebuilds and publishes the changed templates to
   Mandrill.

Conditional content uses Mandrill's merge language: `*|IF:variable|* … *|ELSEIF:other|* …
*|ELSE:|* … *|END:IF|*` and `*|variable|*` for values. Keep those tags exactly as they are —
they are resolved by Mandrill at send time. If you add a new branch, add a matching variant to
the template's file in `fixtures/` so it shows up in the preview gallery.

## Adding a template

1. Create `src/<name>_et.mjml` and `src/<name>_en.mjml` (copy an existing one).
2. Add both to `manifest.json` with their subject line and sender.
3. Add `fixtures/<name>_et.json` / `_en.json` with one variant per content branch.
4. Build, preview, commit, PR.

The template only starts sending once something in `onboarding-service` references its name
(see `EmailType`).

## Directory map

| Path | What |
|---|---|
| `src/` | MJML sources — the files humans edit |
| `src/partials/` | Shared design: head (fonts, colors, button), header (logo), footers |
| `dist/` | Compiled HTML build output (gitignored); CI rebuilds and publishes it |
| `fixtures/` | Sample merge data per template; drives the preview gallery |
| `manifest.json` | Which templates CI manages + subject/sender for each |
| `preview/` | Generated gallery (gitignored) |

## CI

`emails-build` runs on every branch: it compiles every template and runs the tests.
`emails-publish` runs on every master build, whatever the build changed: it rebuilds `dist/` and
updates+publishes exactly the templates in `manifest.json` whose content or subject differs from
what is live in Mandrill; unchanged templates are untouched. Content is compared the way Mandrill stores it: whitespace
runs collapsed and no space before `>` or `/>`. A run whose commit is no longer master's head publishes
nothing: the newer commit's run publishes every template, and an older run finishing after it would put
back what the newer commit changed.

`emails-publish` reads `MANDRILL_API_KEY` from the GitHub `production` environment's secrets. The key
is limited to `templates/info`, `templates/add` and `templates/update` and expires a year after it is
created; in its last month the `mandrill-key-expiry` workflow opens an issue with the rotation steps.

Rollback = revert the commit; CI republishes the previous version.
