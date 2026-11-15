# Google Play kit

Everything needed for the Play Console, apart from the steps only the account owner can do.

| What | Where |
|---|---|
| App Bundle to upload | `dist/Flipfield-1.0.aab` |
| App name, short and full description | `en-US/` |
| Privacy policy page | `privacy-policy.html` |
| App icon (512×512) and feature graphic (1024×500) | `graphics/store-icon.png`, `graphics/feature-graphic.png` |
| Phone screenshots | `graphics/screenshot-*.png` |

## Before you upload

- [ ] Replace `[SOURCE_CODE_URL]` in `en-US/full-description.txt` with the public source code address.
- [ ] Replace `[DEVELOPER NAME]` and `[SUPPORT EMAIL]` in `privacy-policy.html`.
- [ ] Host `privacy-policy.html` at a public address. It can't be a PDF.
- [ ] Publish the source code. `.gitignore` already keeps out `signing/`, `.toolchain/` and build output. Check that `signing/` is not included.
- [ ] Confirm the license terms of `app/src/main/assets/eval.dat`. It comes from the Edax 4.4 release, but no license statement specific to that file has been found. Ask the Edax authors if in doubt.
- [ ] Decide whether to get legal advice on GPLv3's installation rules and Play App Signing.

## Play Console steps

1. Create the developer account ($25 and identity verification). A personal account shows your legal name, country and developer email on Google Play.
2. Create the app: **Game**, **Free**. Free can't be changed to paid later.
3. Upload the bundle to a **closed testing** track.
4. Get at least 12 testers to opt in and stay opted in for 14 days in a row. This applies to personal accounts created after November 13, 2023.
5. Apply for production access. Review usually takes 7 days or less.
6. Publish to production. Each later upload needs a higher `versionCode` in `app/build.gradle.kts`.

Keep `signing/`. It holds the upload key for every future update.

Google signs the Play version with its own key, so uninstall any copy installed from `dist/` before installing from Play. That deletes its saved game and statistics.

## Suggested form answers

| Form | Answer |
|---|---|
| Category | Games > Board |
| Ads | No ads |
| App access | All functionality is available without special access |
| Data safety | No data collected, no data shared |
| Content rating | Game. No violence, sexual content, profanity, drugs, gambling, user interaction or location sharing |
| Target audience | 13 and over. Including children under 13 brings in Google's Families policy |
| News, health, finance, government | No |
