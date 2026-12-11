---
name: carcare-ui-design
description: >
  Material 3 design language and screen-review checklist for CarCareHelper. Use
  when creating or editing Compose screens, theme, icons, or when the user asks
  about UI look, colors, dark mode, layout or "make it pretty". Ends with a
  mandatory review pass for every new screen.
---

# CarCareHelper UI design

Material 3, Compose-only. The design must feel like a calm tool you open next to
the car — dense where it helps (logs, numbers), calm everywhere else.

## Tokens

- **Color**: dynamic color (Material You) on Android 12+; fallback palette in
  `ui/theme/Color.kt` (petrol seed — placeholder branding until a real logo pass).
  Never hardcode `Color(0xFF…)` in screens; reference `MaterialTheme.colorScheme`.
- **Type**: `MaterialTheme.typography` only. Numbers in logs/odometer use
  tabular figures where alignment matters.
- **Spacing**: 4dp grid — multiples of 4 (`4/8/12/16/24`), screen padding 16dp.
  Sub-4dp values (2dp) only for label-over-subtitle micro-stacking, never between blocks.
- **Shapes**: M3 defaults; cards for grouped content (service records), not for
  everything.

## Rules

1. Every composable takes `Modifier = Modifier` as first optional param.
2. Text only via `stringResource(R.string.…)` — RU+EN both (project law); see
   `carcare-conventions`.
3. Every screen composable gets a `@Preview` (light+dark variants for anything
   non-trivial). Previews are cheap tests.
4. Content goes through `Scaffold` with a `TopAppBar`; actions in the bar, not
   floating.
5. Empty states matter: this app starts empty (first vehicle), so every list
   screen needs a friendly empty state — text + one clear action.
6. Lists of records: date + odometer + title + cost at a glance; details on tap.
7. Wear/expiry progress: linear `LinearProgressIndicator` + remaining km/date
   text; color shifts accent → error as wear crosses 80%/100%.
8. Navigation between screens: consult the vendored `navigation-3` skill before
   wiring anything (Nav3, not Navigation-Compose).
9. Icons: Material Symbols; don't import icon libraries ad hoc.

## Screen review pass (mandatory for new screens)

Before calling a screen done, verify ALL of:

- [ ] Light **and** dark theme look right (preview both).
- [ ] RU **and** EN strings fit (Russian runs ~20% longer — check wrapping).
- [ ] Font scale 1.3x doesn't break layout (`Preview(fontScale = 1.3f)`).
- [ ] Empty state exists where a list can be empty.
- [ ] Failure paths give visible feedback (validation, import errors) — not
  just the happy path.
- [ ] Back gesture/navigation works as expected.
- [ ] Touch targets ≥ 48dp.
- [ ] Visual cross-check done with eyes on a real render (emulator screenshot
  or vision-model pass on the PNG) — previews alone don't catch contrast,
  spacing and overlap issues; when using image analysis, treat flaky results
  (failed fetches, misread text) as inconclusive and re-check via the a11y
  dump.
