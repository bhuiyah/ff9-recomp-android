# Launcher redesign (FF9Recomp) — audit and proposal

Status: proposal, nothing built. Prototype (private): https://claude.ai/artifact/Nd8Zq9cNnNZSLRgxvNJpor

The user asked on 2026-12-19 for a complete redesign of the FF7, FF8 and FF9
launchers ("options are hard to find and traverse ... clunky, especially the hotkeys"). FF7Recomp goes first
(~/.claude/task-coord/launcher-redesign.md; FF8 is approved and building); FF9 follows the same structure with FF9's own look. The second screen
(panels, DS view) is not part of this.

Audit: done on the PC's emulator (ff9-emu, 1920x1080, app 1.0.55) because the Thor was offline all day.
Screenshots: work/launcher-redesign/today/ (git-ignored).

## What today's launcher does badly

1. **Settings is one page about 12 screens long**: 9 sections, ~110 controls, and a note under almost every one.
   The section list on the left only scrolls the page.
2. **With a controller the section list doesn't help**: pressing A on "Screens" scrolls there, but Right puts the
   cursor at the top of the page again. Turning on the DS view takes about **78 D-pad presses** (measured). By
   touch it's 3 taps, but you have to know that it's under Screens.
3. **Hotkeys are in six places**:
   - Settings > Hotkeys: the Select combos as a paragraph of text, plus four "own button" buttons that say
     "Fast-forward: none", which reads as if the hotkey is off.
   - Settings > Controls > "Open the panels with" (Off / Start / L3 / R3), which is a hotkey too.
   - Settings > Game > Speed button (names Select + R2) and Battle camera (R3, L2 + stick).
   - Settings > Guide (Select + L1).
   - Memoria's own L3 (High Speed) and R3 (Fast dialog), which are mentioned only in the notes of "Open the panels with".
   - Settings > Buttons: the remap ("the Select combos follow it").
4. **The hotkey picker** asks you to "press a controller button ... or pick one" from a list that scrolls (Select and
   Start are below the fold). It doesn't say what each button already does. Picking a button that another hotkey
   uses takes it from that hotkey without saying so.
5. **Three settings show the panels on one screen**, in three sections: Button for the panels (Display),
   Open the panels with (Controls), and the Second screen hotkey (Hotkeys).
6. **The same name means two things**: "Battle menu" (Settings > Screens: the second screen's battle menu) and
   "Battle menu" (Memoria > Interface: Steam or PlayStation command layout). There are also three things called
   "Saves": the menu's Saves page, Game files > Saves (bring saves from the PC) and Memoria > Saves.
7. **Mods is three menu entries** (Mods, Get mods, Downloads), and the Mods page puts five profile buttons
   (New, Rename, Share, Home shortcut, Ready-made setups) before the list.
8. **Layout is three checkboxes** (Portrait, Side by side, Side by side: panels on the left) that can't really be
   combined, and they sit among picture settings.
9. **Speed is spread over five settings**: Boosters, Speed-up booster, Speed button, Speed only, plus the
   Fast-forward hotkey.
10. **Touch settings are split**: Touch controls and vibration are under Controls, but "Arrange touch controls"
    and "Touch buttons shown" are buttons at the end of the Guide section.
11. **Frame rate is at the top and Frame generation is far below it.** "Memoria settings" is a button at the top
    and a section at the end, and its page says some of its settings are in Settings.
12. **The help line** at the top says "Game ready · Mods 1 on · Frame rate". It gets cut off on narrow screens
    ("Smooth 60...") and keeps the crash line until the next game.

Taps today (touch / controller presses, starting from the launcher as it opens):

| Task | Touch | Controller |
|---|---|---|
| Turn on the DS view | 3 (Settings, Screens, DS view) | ~78 (measured) |
| Change the speed-up booster | 3 + the arrows | ~43 (counted) |
| Pick a mod profile | 3 (Mods, Switch..., the profile) | ~6 |
| Play from a save state | 2 + scrolling (Saves, Play from here) | ~8 |

## The proposal

**FF8's layout, in FF9's look** (the user asked on 2026-12-19 for FF9 to be more like FF8's prototype,
https://claude.ai/artifact/4K3Ptw1SrT3qKGtkgau4Bf). On the 1920x1080 screen:

- a **HELP** window across the top that says what the row under the hand does, so the pages carry only names and values;
- the **menu** in its own window on the right: Play, Mods, Saves, Settings, Controls, Game, Help (the same seven as FF7 and FF8);
- a small **PLAY** window under the menu: Memoria, Moguri, how many mods are on, Frame rate, Second screen, the profile;
- one big **page** window on the left, with tabs along its top that the Thor's L1/R1 switch.

FF9's own look: blue-grey stone windows with silver frames, the white glove cursor, FF9's gold for the cursor's
row and the chosen tab, small-caps window tags (HELP, PLAY).

Each row is **a name and its value**. A (or a tap) opens the choices **in place** under the row, and the one in use is gold.

- **Play**: Continue (the newest save's place) with Play and "Another save…", and "At a glance": Frame rate,
  Second screen, Speed-up booster, Widescreen. A opens a row's choices right there and you stay on Play;
  the same settings are also in Settings.
- **Mods**: Installed (the profile is the first row) / Get mods / Downloads.
- **Saves**: Save states / Save files (with "Bring saves from the PC", from Game files) / Steam Cloud.
- **Settings**: opens on **seven groups, each showing its current values**, with "Find a setting" above them:

| Group | Rows |
|---|---|
| Picture | Widescreen, Picture, Resolution, Colour saturation, Sharpen, CRT filter (one choice: Off / Classic / TV / Sharp monitor / Soft TV), RetroArch shader ›, Mod overlay size, Show FPS |
| Speed and frame rate | Frame rate, Frame generation ›, Speed-up booster, Speed button, Speed only (no cheats) |
| Game rules | Boosters, Battle+ revives, Fast dialog, Battle camera, Rumble, Memoria's own settings › (its groups and Edit Memoria.ini; its "Battle menu" becomes "Battle command layout") |
| Second screen | Use the second screen, Style (DS view / Panels), On one screen (Game only / Portrait (phones) / Side by side / Side by side, panels on the left: one choice instead of three checkboxes), DS view on one screen too, Button for the panels, Command deck, Battle menu, Always the full view, Dim in cutscenes, Missable warnings, Swap screens, Guide page › |
| Sound and text | Language, Music volume, Sound volume, Voice acting boost, Launcher sounds |
| Start and updates | Quick Launch, Close the app after the game, When the game starts, Skip logos, Updates, Launcher rotation, Lock rotation, Picture-in-picture |
| Storage | Game files and saves, Mods folder ›, Temporary files › |

- **Controls**: Shortcuts / Buttons (Swap confirm and cancel, Analog walk and run, Button layout ›, Button layout on the
  on-screen pad too, Keyboard keys ›) / On-screen pad (Show the on-screen pad, D-pad style, Hide it after, Vibrate when
  pressed, Vibration strength, Arrange touch controls ›, Buttons shown ›).
- **Game**: Files (the game, Repair and Download from Steam, Import again) / Achievements.
- **Help**: Report a problem, What's new, Quit.

**Controls › Shortcuts lists every button combination, one line each, as button caps** (FF8's way):

| Shortcut | Buttons |
|---|---|
| Fast-forward on / off | Select + R2 (or a button of its own) |
| Keep a save state | Select + R1 (or a button of its own) |
| Guide or party panels | Select + L1 (or a button of its own) |
| Leave the game | Select + Start, held (or a button of its own) |
| Open the panels (one screen) | Off / Start / L3 / R3 (was "Open the panels with" under Controls) |
| High Speed (Memoria's own) | L3 |
| Fast dialog (Memoria's own) | R3 |
| Battle camera | Right stick, L2 + stick, R3 (in battle) |

A on a shortcut opens the buttons in place: press one on the controller, or tap one. **Resting on a button, the HELP
line says what it would take over** ("R3 then does only fast-forward in game. It stops doing: Fast dialog (Memoria's
own), and in battle the game's camera view."). That replaces today's scrolling list, which says nothing about the buttons.

Taps with the proposal:

| Task | Touch | Controller |
|---|---|---|
| Turn on the DS view | 2 (Play: At a glance › Second screen, then DS view), still on Play | 3 |
| Change the speed-up booster | 2 (At a glance) | 4 |
| Pick a mod profile | 3 (Mods, Profile, the profile) | 4 |
| Play from a save state | 2 (Saves, Play from here) | 3 |
| Give fast-forward its own button | 3 (Controls, the row, the button) | ~4 |

## What stays

The setting keys and what they write stay the same: Settings.OPTIONS keeps its keys, and only the labels and
grouping change. `portrait`/`side`/`side_left` become one choice in the launcher and are written to the same
keys, and `crt_filter`/`crt_style` likewise. Nobody's settings change on updating. The second screen stays as it is.

## Building it (after the user's yes)

- FF8 shipped its redesign as 0.4.28 (2026-12-19) this way, and FF9 can do the same: keep today's Settings page as
  classicSettings(), cut its sections by heading and turn them into rows. A label + RadioGroup becomes one row whose
  choices call RadioButton.performClick, so every listener runs as before; a CheckBox becomes an On/Off row; each
  explanation becomes the row's HELP text. Pitfalls: ~/.claude/task-coord/launcher-redesign-ff8.md and FF8Recomp
  docs/NOTES.md (2026-12-19).

- Follow FF8's build (FF8Recomp, approved and being built on 2026-12-19) so the three launchers share their code shape:
  the HELP / menu / PLAY / page windows, a row view (name + value, A opens the choices in place, the note goes to HELP on
  focus), tabs with L1/R1, Settings' seven groups and search over Settings.OPTIONS.
- A Shortcuts page that reads and writes GameActivity.HOTKEYS and `panel_key`, with the takeover line in HELP
  (setHotkey's conflict check).
- Test on the Thor: every section, with a controller and by touch, then release.
