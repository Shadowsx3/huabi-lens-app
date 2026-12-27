# Huabi Lens landing page

This folder is the complete static landing page for Huabi Lens. It is plain
HTML, CSS and JavaScript with no build step, no package manager, no tracker
and no third-party requests. Everything it needs is inside `site/`.

## Files

| Path | Purpose |
| --- | --- |
| `index.html` | The page: hero, features, play anything band, real screens, install, privacy, FAQ and footer. |
| `styles.css` | The paper and ink visual system, responsive layout, handheld illustration and gallery frames. |
| `script.js` | Resolves download and source links, sets meta URLs and updates the footer year. |
| `config.js` | Optional overrides for custom domains or self-hosted copies. |
| `assets/fonts/` | Web subsets of Zen Maru Gothic and LXGW WenKai (WOFF2) plus their OFL licence files. |
| `assets/licenses/` | GPL-3.0 text and concise third-party notices. |
| `assets/screenshots/` | Real app screens and the original handheld illustration (see below). |
| `assets/favicon.svg`, `favicon-32.png`, `apple-touch-icon.png`, `icon-192.png`, `icon-512.png` | Original favicon and app icons. |
| `assets/og-card.png` | 1200 x 630 social preview card. |
| `site.webmanifest` | Basic installable web app metadata. |
| `robots.txt` | Allows search engines to index the site. |

## Screenshots and illustration

All images in `assets/screenshots/` are clean real app screens captured on a
phone (status bar cropped) or the original pixel-art illustration drawn for the
handheld section. No commercial game footage, game names, logos, ROMs or
third-party marks are used.

| File | Used for | Source |
| --- | --- | --- |
| `home.png` | Hero phone, gallery | Real Home screen, top (Korean to English). |
| `ocr.png` | Hero back phone, gallery | Real OCR models and profiles screen. |
| `grammar.png` | Gallery | Real Korean grammar guide with a point expanded. |
| `gba-library.png` | Emulator band card, gallery | Real retro game emulator library, empty state (8 consoles). |
| `home-read.png` | Gallery wide row | Real Read and Immerse card. |
| `tools.png` | Gallery wide row | Real Language learning card (Ask, Review deck, Anki, Yomitan, Sluka, Korean grammar guide). |
| `library.png` | Gallery wide row | Real Reading library screen, empty state with Try a sample story. |
| `scene.png` | Handheld LCD illustration | Original pixel-art scene and Japanese line created for this page. |

The handheld console around `scene.png` is a CSS illustration modeled on the
real app screen. If you replace screenshots, keep the same file names and
dimensions, or update the `width` and `height` attributes in `index.html`.
Aim for portrait PNGs 1080 x 2238 for the phone screens (the taller empty console library shot is 1080 x 2498 and keeps its natural height).

## Deploying on GitHub Pages

The workflow at `.github/workflows/pages.yml` publishes `site/` to GitHub Pages
with the official artifact actions. It runs on pushes to `main` that touch
`site/**` or the workflow file, and it can be started by hand from the Actions
tab.

1. Push the repository to GitHub.
2. Open the repository's **Settings > Pages**.
3. Under **Build and deployment**, set **Source** to **GitHub Actions**.
4. Push a change under `site/` (or run the workflow with **Run workflow**).

The build job has read-only permissions (`contents: read`, `pages: read`). Only
the short deploy job receives `pages: write` and `id-token: write`, which is
what `actions/deploy-pages` needs.

## Download, releases, source and contact links

Nothing repo-specific is hard-coded in the page. On a GitHub Pages project
site (`https://<account>.github.io/<repository>/`), `script.js` derives these
links from `window.location` at runtime:

- **Download latest APK** -> `https://github.com/<account>/<repository>/releases/latest`
- **View releases** -> `https://github.com/<account>/<repository>/releases`
- **View source code** -> `https://github.com/<account>/<repository>`

The account and repository names are never written into visible copy. The
**Download latest APK** and **View releases** links keep those exact labels.

### Custom domain or self-hosted copy

On any host that is not `*.github.io`, fill in `site/config.js`:

```js
window.HUABI_SITE = {
  releasesUrl: "https://example.com/path/to/releases/latest",
  sourceUrl: "https://example.com/path/to/source",
  supportEmail: "hello@example.com"
};
```

- `releasesUrl` sets **Download latest APK**. If it ends in `/releases`, the
  page uses `/releases/latest` for the download button and the index for
  **View releases**. If it ends in `/releases/latest`, **View releases** uses
  the parent `/releases` index. A single release page also works for both.
- `sourceUrl` sets **View source code** and can be any `http` or `https` URL.
- `supportEmail` adds an **Email us** link in the footer. Leave it empty to
  keep that link hidden.

Empty values fall back to GitHub Pages detection. If the page is on a custom
domain with empty values, download links point to the install section,
**View releases** and **View source code** stay hidden, and a short note under
step 1 explains that direct links are not configured for that address yet.

To preview locally, run a static server from the repository root, for example
`python3 -m http.server 8000 --directory site`, and open
`http://localhost:8000/`. Links that need GitHub Pages detection stay in their
unconfigured state on localhost unless `config.js` is filled in.

## Editing notes

- **No external requests.** Fonts, styles, scripts, icons and images are all
  local. There are no CDNs, analytics, cookies or embedded third-party frames.
- **Content Security Policy.** `index.html` sets a strict CSP that allows only
  same-origin scripts, styles, fonts, images and connections (`data:` images
  are allowed). Keep JavaScript in `script.js` and styles in `styles.css`
  rather than adding inline `<script>`, `<style>` or `style=""` attributes.
- **Fonts.** The WOFF2 files in `assets/fonts/` are subsets of the app's
  Zen Maru Gothic and LXGW WenKai fonts, limited to the glyphs used on this
  page plus Latin, kana and punctuation. If you add copy with new Japanese or
  Chinese characters, rebuild the subsets with `fontTools`
  (`python -m fontTools.subset --flavor=woff2`) from the original TTFs and keep
  the OFL files beside them.
- **Social preview.** `script.js` fills `og:url`, `og:image` and the canonical
  link with absolute URLs at runtime. For scrapers that do not run JavaScript
  and for a custom domain, you can replace the relative `og:image` and add an
  absolute `og:url` in the `<head>` of `index.html`.
- **Copy rules.** Keep the page free of em dashes, en dashes, old project
  names, official exam names, personal account names and game titles. Keep the
  emulator wording clear: no games, ROMs or BIOS files are included. Use the
  built-in handheld or float the lens over other games and emulators; do not
  claim that other emulators are bundled.
- **Accessibility.** Preserve the heading order, alt text, the skip link and
  keyboard focus styles. Motion is limited to small hover lifts and sparkle
  bobbing and is turned off under `prefers-reduced-motion`.
