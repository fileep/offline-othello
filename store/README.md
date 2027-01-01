# Google Play kit

Everything needed for the Play Console, apart from the steps only the account owner can do.

| What | Where |
|---|---|
| App Bundle to upload | `dist/Offline-Othello-1.2.1.aab` |
| App name, short and full description | `en-US/` |
| Release notes for 1.2.1 | `en-US/release-notes-1.2.1.txt` |
| Privacy policy page | `privacy-policy.html` |
| App icon (512×512) and feature graphic (1024×500) | `graphics/store-icon.png`, `graphics/feature-graphic.png` |
| Phone screenshots | `graphics/screenshot-*.png` |

## Before you upload

- [x] `en-US/full-description.txt` links the source at https://github.com/fileep/offline-othello. That address works once the GitHub repository is renamed from `flipfield-reversi`.
- [x] `privacy-policy.html` names the developer as Filip, with janderfilip@gmail.com for questions (the same name and email as the Play developer account). Its effective date is 2026-11-29, and it covers the camera and game export.
- [x] `privacy-policy.html` is live at https://fileep.github.io/offline-othello/store/privacy-policy.html. GitHub Pages was turned on 2026-11-30 and serves the `main` branch, so a pushed change goes live in about a minute. That is the address for Play Console's privacy policy field.
- [x] The app's About screen links the privacy policy too (added 2026-12-28). Google Play asks for the link in the app as well as in the listing.
- [x] Source code published at https://github.com/fileep/offline-othello (pushed 2026-11-29, without `signing/`, `.toolchain/`, build output or the developer's own photos). Push again before each release.
- [ ] Confirm the license terms of `app/src/main/assets/eval.dat`. It comes from the Edax 4.4 release, but no license statement specific to that file has been found. Ask the Edax authors if in doubt.
- [ ] Decide whether to get legal advice on GPLv3's installation rules and Play App Signing.
- [x] Phone screenshots retaken on 2026-11-16 from the current build, at 1236×2400. They are rendered on the computer: games against the engine use its WebAssembly build, and the rest use the test engine. Retake them if the screens change again.

## Play Console steps

1. Create the developer account ($25 and identity verification). A personal account shows your legal name, country and developer email on Google Play.
2. Create the app: **Game**, **Free**. Free can't be changed to paid later. *(Done 2026-12-28.)*
3. Upload the bundle to a **closed testing** track. *(1.2, versionCode 3, live on the "Alpha" track since 2026-12-28. 1.2.1, versionCode 4, uploaded and submitted for review on 2027-01-01.)*
4. Get at least 12 testers to opt in and stay opted in for 14 days in a row. This applies to personal accounts created after November 13, 2023.
5. Apply for production access. Review usually takes 7 days or less.
6. Publish to production. Each later upload needs a higher `versionCode` in `app/build.gradle.kts`.

Keep `signing/`. It holds the upload key for every future update.

Google signs the Play version with its own key, so uninstall any copy installed from `dist/` before installing from Play. That deletes its saved game and statistics.

## Names and trademarks

Checked on 2026-11-15. This is a summary, not legal advice.

- **Othello** is a registered trademark of MegaHouse Corporation. In the US it covers board games (Reg. 1055196), game software (Reg. 5078265) and online games (Reg. 5078276).
  - A few apps are licensed: they say "Official" and credit "TM & © Othello, Co. and MegaHouse".
  - Most others use the name unlicensed and haven't been challenged. Google acts only when the owner complains.
- **Reversi** is a registered EU trademark of Ravensburger AG: word mark 004306288, class 28 "games and playthings", renewed in November 2024. EU marks registered before 2021 also became UK marks.
  - Apple turned down apps named Reversi for Germany in June and September 2026 at Ravensburger's request.
  - No live US Reversi mark was found.
- **Decision (2026-11-16):** the app is named **Offline Othello**, using the Othello name as many unlicensed apps do, at the developer's own risk and without a licence from MegaHouse.
  - The store title is "Offline Othello: Strategy Game", not the bare name, so it doesn't pass for the official app.
  - The description and the app's About screen both say the app is independent and not affiliated with or endorsed by MegaHouse.
  - "Reversi" isn't used anywhere, so Ravensburger's mark isn't involved and the app can be released everywhere, the EU and UK included.
  - The package name is `app.offlineothello`, set on 2026-11-29 so it matches the name before the first upload. It can't change after that. Builds made before then used `app.flipfield`, which Android treats as a different app.
- **If a complaint comes:** Google passes it on and may remove the app until it's fixed. A removal can turn into a strike on the developer account if it isn't dealt with.
  - Answer within the deadline.
  - The fallback name is **Desdemona** (Othello's wife in the play). No game or app trademark by that name was found, and the app used it briefly on 2026-11-15. Renaming touches `strings.xml`, the title and About text in `MenuScreens.kt`, the tutorial's welcome step, the export file name, the store texts, the privacy policy and the feature graphic. The package name would stay `app.offlineothello`, which only shows in the Play Store address.
- The rules of the game are free to use. Copyright does not protect a game's idea or its method of play.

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
