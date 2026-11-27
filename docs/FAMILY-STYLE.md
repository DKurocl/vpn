# One family: Earbuds, VPN, Music

The owner's apps must look and move as if one team made them, and as Android 17's Settings and
Pixel apps do. Anything new follows these rules; anything that differs is a bug.

## Type

- Google Sans Flex, bundled, standard roundedness (no ROND axis), optical size from the text size in
  dp (`Density.flex` in Theme.kt). The same `appTypography()` in every app.
- Page titles: one regular 28 sp title (headlineSmall at 28/36 sp), never a large collapsing title.

## Surfaces

- Page `surfaceContainer`; rows `surfaceContainerHigh` in dark, `surfaceBright` in light; controls
  on rows `surfaceContainerHighest` (`Surfaces` in Theme.kt).
- Splash and window background: `@android:color/system_surface_light` / `system_surface_dark`.

## Structure

- Top bar: back in a tonal circle, then the title; actions on the right, each its own tonal circle
  8 dp apart (`DeviceTopBar`, `HeaderActionButton`).
- Section titles: primary colour, titleSmall, 16 dp from the group's edge.
- Groups: M3 Expressive segmented rows, 2 dp gaps.
- Icons: only entries that open a section carry one, in a coloured disc of a fixed Settings hue
  with a filled symbol (`Accent`). Rows inside a page are text only.
- Switches: Pixel Settings switch (check when on, cross when off, standard motion without
  overshoot), always on the row's vertical centre (`SwitchRow`, `PixelSwitch`).
- Choices: the row shows the current value; a tap opens a page of radio rows; picking goes back.
  No dialogs with lists, no buttons or expanders inside rows.
- A page's single on/off: the main switch bar (`MainSwitchBar`) at the top.
- Unknown values: a hyphen. Never U+2013 or U+2014.

## Motion

- Opening from the launcher icon: the launcher icon on its plate plays its own gesture (its full
  length, `windowSplashScreenAnimationDuration`); then the icon settles to 92 % and fades in 130 ms,
  the whole splash (plate included) fades in 160 ms, both as ViewPropertyAnimators so they run on the
  RenderThread at the screen's full rate, and the page fades up from 110 ms over 270 ms with a 16 dp
  rise. Nothing flies across the screen and no plate lingers.
- Everything else: the theme's `MotionScheme.expressive()` springs; switches use
  `MotionScheme.standard()`. No idle loops; numbers roll (`RollingText`); a change shows at once and
  is corrected only if the device refuses it.
