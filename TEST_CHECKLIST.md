# Reel Saver Manual & Automated Test Checklist

## Automated Tests (`app/src/test/java/com/reelsaver/ReelParserTest.kt`)
- [x] Extract URL from shared text
- [x] Shortcode extraction (`/reel/`, `/reels/`, `/p/`, `/tv/`, `user/reel/`, `instagr.am`)
- [x] `/share/` & `instagr.am` redirect detection
- [x] Tracking parameter stripping (`?igsh=`, `?evlk=`, `?fqnt=`, `#fragment`)
- [x] GraphQL single video parsing (including `for (;;);` prefix)
- [x] GraphQL carousel parsing (mixed photo + video)
- [x] `video_versions` quality selection (`BEST`, `MEDIUM`, `LOW`)
- [x] Embed HTML `contextJSON` and `EmbeddedMediaImage` parsing
- [x] Page HTML `og:video` parsing
- [x] Caption parsing (GraphQL, embed `.Caption`, page `og:description`)
- [x] Media URL host allow-list (`isAllowedMediaUrl`)
- [x] WebView login domain allow-list (`isAllowedWebViewHost`)
- [x] File name sanitization (`sanitizeFileName`)
- [x] Secret redaction (`scrubSecrets`)
- [x] Input length cap (`extractUrl`)

## Manual Device Checklist (verify after installing APK)
### Home
- [ ] Empty link disables Download button
- [ ] Invalid / non-Instagram link shows friendly error
- [ ] Link with extra text or spaces extracts cleanly
- [ ] Airplane mode / no internet shows clear error + Retry button
- [ ] Cancel button stops download and deletes partial file from Gallery
- [ ] Audio-only (M4A) chip saves playable `.m4a` to `Music/ReelSaver`
- [ ] Copy caption button copies full caption & hashtags

### Multi-item Carousels
- [ ] Select none disables "Download selected"
- [ ] Select one / multiple downloads only chosen items
- [ ] Download all saves every item in order

### Downloads & History
- [ ] Empty states display cleanly in light & dark mode
- [ ] Delete button shows confirmation dialog before deleting
- [ ] History re-download opens Home with link filled in
- [ ] Audio items show music icon and open in audio player

### Profiles
- [ ] Login stays on Instagram/Facebook/Google login hosts only
- [ ] Recent-apps screen hides Profiles content (`FLAG_SECURE`)
- [ ] Log out clears cookies, cache, history, form data, and WebStorage
- [ ] Switching tabs cancels in-flight profile request
- [ ] Private account not followed shows clear message
- [ ] Rate-limit (`429`) / expired session shows clear message

### Lifecycle & Appearance
- [ ] Rotate screen during idle and after paste
- [ ] Light, Dark, and System default themes render legibly
- [ ] Cold start shows no jarring white flash in dark mode
- [ ] Share sheet works when app is closed and already open
