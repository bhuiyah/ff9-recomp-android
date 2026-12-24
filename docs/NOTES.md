# Notes

## Layout
- `src/host/` the native host: embeds Mono, implements UnityEngine internal calls.
- `tools/` PC-side scripts: `cil.py` (ECMA-335 reader), `unity_surface.py` (engine-call survey),
  `gen_host_tables.py` (stub table + JIT token lists), `unity_sf.py` (Unity 5.2 serialized
  files), `dll_seeds.py` (export seeds for FF7Recomp's pcrecomp lift), `build_host.sh`.
- Not in git (game-derived or downloaded): `work/FF9-memoria` (copy of the game with Memoria
  installed), `out/` (generated tables, logs), `dl/` (Memoria Patcher, .NET 8 Mono runtime
  nupkg), `ref/` (Memoria source files for reading).

## Thor
- Wi-Fi adb; `$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe` with `MSYS_NO_PATHCONV=1`.
- Device staging: `/data/local/tmp/ff9` (`bcl/` .NET 8 libraries and native .so files,
  `managed/` game DLLs, `tokens/`, `game/` = working directory with Memoria.ini,
  StreamingAssets and `x64/FF9_Data`).
- Before using it: check FF7Recomp isn't running (the user may be playing). Put it back to
  sleep afterwards.

## Mono embedding (.NET 8.0.30, android-arm64)
- `monovm_initialize` properties: TRUSTED_PLATFORM_ASSEMBLIES, NATIVE_DLL_SEARCH_DIRECTORIES,
  APP_CONTEXT_BASE_DIRECTORY, `System.Globalization.Invariant=true`,
  `System.Resources.UseSystemResourceKeys=true` (avoids a resource cctor crash).
- The host thread must be inside `mono_threads_enter_gc_unsafe_region` to use object APIs.
- Engine functions are registered cooperative: `mono_add_internal_call_with_flags(name, fn, 1)`.
- Exception `ToString` from native code can abort; only ask for it when debugging (`FF9_WHY`).

## Unity 5.2 serialized files (format 15)
- Big-endian header (metaSize, fileSize, version, dataOffset), endianness byte at 16 (0 =
  little), metadata from 20: version string, platform, typetree flag (0 in this build),
  types (classID, 16-byte script hash if classID < 0, 16-byte hash), objects (aligned:
  pathID i64, offset, size, typeIndex, classID u16, scriptIndex i16, stripped u8),
  script types, externals.
- level0 = splash scene: `Camera_SplashTitle` (Camera + `SplashScreen`), `SplashTitle`
  (SpriteRenderer).

## Engine notes (M1-M3)
- Engine calls: every UnityEngine internal call is a jump thunk (out/host/ue_thunks.S) through
  ue_icall_table; FF9Engine fills slots with its [Icall] methods' compiled code. Registering
  managed methods with Mono directly broke when a caller got compiled (and the icall resolved)
  before registration finished.
- Debug switches (FF9_ENV): FF9_FRAMES, FF9_SHOT=f1,f2:dir, FF9_DRAWLOG=frame, FF9_DUMP_FRAME=frames
  (+FF9_INSPECT=Types or FF9_INSPECT_GO=Name_With_Underscores), FF9_TRACE_FIELDS=Type,
  FF9_DUMP_TREE=classId, FF9_DUMP_GLSL, FF9_SKIP_SHADER, FF9_ONLY_Q/FF9_SKIP_Q, FF9_DUMP_TEX,
  FF9_TRACE_MESHCOL, FF9_STOP_ON_EXCEPTION.
- Text fields (issue 6, Core/TextInput.cs): Input.inputString is empty here, so a selected UIInput
  (the naming screen) posts its text to the host and GameActivity shows Android's keyboard in a
  dialog when no controller is connected (or touch controls are forced on); the reply goes in
  through UIInput.value. Controller: Confirm twice keeps the default, Menu resets it.
  FF9_TEST_NAMING=character opens the naming screen in a field.
- Battles after a narrow field camera (issue 5, Core/Widescreen.cs): PSXCameraAspect applies
  NarrowMapList.RestrictedCams by fldMapNo and the old FieldMap's camIdx, which still name the field
  in a battle (Prima Vista cargo room, map 50 camera 1, before the first battle): camIdx is cleared
  in battles and on the world map. To test: New Game, the candle, the naming screen, first battle.
- Memoria's own log (game/Memoria.log on the device) explains most startup failures.
- Gotchas found: serialized 1/2-byte script fields align to 4 except inside arrays; format-15
  objects' type ID is the class ID (match type trees by it); AnimationCurve wrap modes are
  Unity's internal enum (0 ping-pong, 1 repeat, 2 clamp); CharacterInfo uv is bottom-left with
  positive height and vert.y is relative to the ascent; Memoria casts SoLoud handles to int (C++
  objects are allocated below 2 GB, src/host/lowmem.cpp: 1 GB when free, else the first free
  64 MB-aligned place below 2 GB, since a Pixel 5 has 1 GB taken (issue 2); FF9_TEST_LOWMEM_TAKEN=1
  blocks 1 GB to test that); .NET 8 rejects relative
  Assembly.LoadFile (detour in Compat.cs); Android .NET crypto needs a JVM (src/host/crypto.c).
- Memoria.ini on the device: [Audio] Backend = 2 (SoLoud).

## APK (M5)
- `bash tools/build_apk.sh` -> `android/app/build/outputs/apk/release/app-release.apk`, signed with the
  key in ~/.ff9recomp/keystore.properties (or FF7Recomp's). Contents: libff9.so, Mono's .so files,
  assets/runtime.zip (.NET 8 class libraries + FF9Engine.dll). No game files.
- On the device: Launcher -> Import game folder (SAF) copies the player's Memoria-installed FF9
  folder to Android/data/com.ff9recomp/files/game (skips x86, *.exe, Mono, Plugins) and sets
  [Audio] Backend = 2. The game runs in its own process (:game); log in files/ff9.log and logcat FF9.
- UnityEngine's internal calls are enumerated at run time from the player's UnityEngine.dll and
  bound to numbered thunks (tools/gen_thunks.py), so nothing game-derived is compiled in.
- Moguri Mod (~5 GB) is installed with Memoria's Mod Manager on the PC before importing; Memoria
  loads it from the game folder as on PC.

## Battle effects plugin (FF9SpecialEffectPlugin.dll)
- Memoria's SFXRework still calls the plugin every battle frame (`SFX_UpdateCamera`: the PSX
  battle camera, 13 floats) and for camera sequences, so battles need it.
- src/host/sfx_plugin.c loads the player's DLL from `x64/FF9_Data/Plugins` at run time:
  sections into an mmap, DIR64 relocations, each IAT slot pointed at a stub address that the
  interpreter hands to `host_call` (msvcr120/msvcp120/kernel32 calls implemented there), then
  DllMain. The game's `SFX.Callback` is a native function pointer and is called directly.
- src/host/x64emu.c: an x86-64 interpreter (guest addresses = host addresses; Windows x64
  calling convention; flags computed eagerly; SSE scalar/packed). Unknown opcodes stop the
  call with a log line (`x64emu: unknown ... at`), never crash.
- Nothing derived from the DLL is generated, stored or shipped.

## More debug switches (2026-11-14)
- `FF9_ARGS="-memoria-battle+1"`: extra game arguments (`+` separates; Memoria's launch options:
  `-memoria-battle N`, `-memoria-party a,b`, `-memoria-seed N`, `-memoria-autoload`).
- `FF9_MEMSTAT=n` (+`FF9_MEMSTAT_MAPS`, `FF9_MEMSTAT_TYPES`): memory, mappings, objects by type.
- `GLTRACE=1` build + `FF9_GL_TRACE`: GL call counts per report.
- `FF9_EXC_OFFSETS`: IL offsets in exception stacks. `FF9_MONO_OPTS="--optimize=-inline"`.
- `FF9_DUMP_RT=name` with `FF9_DUMP_FRAME`: render texture contents. `FF9_TRACE_DRAWTEX`.
- `FF9_SKIP_CAMERA=Name@depth`, `FF9_SKIP_SHADER`, `FF9_NO_RENDER_FROM`, `FF9_TRACE_SCENE`.
- `FF9_SFX_TRACE`, `FF9_SFX_STUB`, `FF9_SFX_PLUGIN=path`.

## Gotchas found
- Prefab assets must not run scripts or render (the MBG prefab's camera wiped the field).
- Shader values the shader doesn't declare in Properties come from the globals even when the
  material has a saved copy (field fades, `_MatrixRT`).
- Matrix4x4 is serialized by row (e00 e01 ...); UnityEngine.Matrix4x4's fields go by column.
- Screenshots must force alpha 255 (cameras clear with alpha 0.02).
- Renderer.material / MeshFilter.mesh copy once per renderer, not per call.
- Known: during the opening FMV (field 70, which has no walk mesh by design) the player's
  FieldMapActorController throws in MovePC every frame (walkMesh is null); the game carries on
  to the cargo hold after the movie. Not yet known whether Unity avoids it. Logged once (repeats
  of the same exception are collapsed: first 3, then one line per 1000).
- App: Mono on Android renames DllImport "__Internal" to "libmonodroid.so" (map it to the host).
- App input: a press stays visible to the game for at least 80 ms (taps shorter than a frame,
  several pad readers per frame).
- A component's name is its GameObject's (`transform.name`). Memoria finds bones with
  `GetChildByName` (battle targeting, smooth animation); components now copy the GameObject's
  name when created, cloned or renamed. Returning `g.Name` from the `Object::get_name` icall
  instead corrupted strings after a GC (not understood; avoid adding logic to that icall).
- `-memoria-battle 1` is too hard for a level-1 Zidane (enemies hit for 600-800); use
  `-memoria-seed 1` to get one turn. 302 is a scripted battle (no party input).

## App layer (ported from FF7Recomp, 2026-11-14)
- adb test API (TestControl, DUMP-protected): `am broadcast -a com.ff9recomp.test.GET|SET|STOP|REPORT -n com.ff9recomp/.TestControl`,
  `am start -n com.ff9recomp/.LauncherActivity -f 0x24000000 --ez test_play true`,
  `am broadcast -a com.ff9recomp.test.PAD -p com.ff9recomp --ei buttons 0x1000 --ei ms 150` (XInput bits).
- Settings (Settings.java) live in the launcher's prefs and are written into game/Memoria.ini on Play
  (read/written as ISO-8859-1: the file is not valid UTF-8).
- Sleep/background: surfaceDestroyed hands the engine a null window (generation handshake in
  android_jni.c); Gfx/Device.ChangeWindow drops the EGL surface, waits (SoLoud muted), recreates it.
- Select+Start held 1 s: Leave dialog (the game sees neither button while both are held).
- Report a problem: zip with ff9.log (+prev), Memoria.log/.ini, java-crash.txt, tombstone/ANR records.
- Launcher: FF7Recomp's layout (commands left, help line top, page window right) in FF9 colours.
- Mods: Memoria's catalog (files/mods/catalog.xml); installs into game/<InstallationPath>, FolderNames
  ordered by catalog priority; .7z unpacked by src/launcher/un7z.c (libff9launcher.so, LZMA SDK).
  A solid block's files are written as they are decoded (issue 58: Moguri's 3.9 GB block was split
  through a mapping, 4 GB of RSS). Unpack folders left by a closed app (game/.unpack-*) are removed.
- Save states: copies of Memoria's autosave (files/savestates/slotN.dat); resume = restore +
  -memoria-autoload (start of the place, not the exact moment). Select+R1 in game.
- Achievements: steamwrapper stand-in (src/host/win32.c) reports Steam ready, answers the stats
  callbacks and appends unlocks to files/achievements.txt (FF9_ACHIEVEMENTS); SteamLink syncs (app 377840).
- Menu sounds: Core/UiSounds.cs writes sound ids 101-103 (cancel, buzzer, cursor) as Ogg to files/ui-sounds.
- Second screen: Core/Companion.cs JSON (FF9_COMPANION) -> CompanionView; Select+L1 swaps in the guide page.
- adb: `am start ... --ez test_play true --es test_args "-memoria-battle 336"`; TestControl SET takes guide_url.
- Tested 2026-11-14: Masked Man, Alexandria (meeting-room dialogue choice loops on the wrong answer, by
  design), in-game menu and Item screen, Smooth 60 fields and battles, battles 4 6 21 52 73 300 clean.
- Rumble: the game calls XInputGamePadSetState only where a scene has a vibration track (none seen yet;
  the host logs "rumble l r").
- Opening-movie error (field 70, FieldMapActorController.MovePC IL_061f): Memoria's own line
  `if (Configuration.Control.PSXMovementMethod) actualMoveVec *= this.fieldMap.walkMesh.GetTriangleSlopeFactor(...)`
  has no null check and field 70 has no walk mesh by design (HonoluluFieldMain guards it elsewhere).
  A Memoria bug, not the engine's; harmless (the game carries on).
- `FF9_IL_DUMP=Type::Method:fromHex:toHex`: prints a game method's IL with tokens resolved (on the device;
  no .NET runtime on the PC). `FF9_WARP_WORLD=frame:wldMapNo`: rough world-map switch for tests.
- Rumble reaches the game's XInput path (pad reported connected); FF9 vibrates only at scripted moments.
- Rumble sticking (issues 39, 40): vib.VIB_service sends a level each tick only while the track's sample
  is above zero, and nothing when it drops to zero, the field changes or its caller stops (PS1 pads were
  rewritten every frame). The host treats a level not repeated for 200 ms as off (input.c ff9_rumble_now).
- 2026-11-14: a shared save file (Steam forum, SavedData_ww.dat, slot 2: Alexandria, Gegalrich Shores on
  the world map, Dali Inn at Lv 99) is kept on the Thor only (/data/local/tmp/ff9/save_shared), never
  in the repository. `FF9_LOAD_FILE=frame:slot:file` (0-based; slot 2 FILE03 = 1:2) loads one from the
  title like the Load Game screen; the app takes `--es test_load 1:2` on test_play.
- Shader register bug (fixed): oT1..oT9 parsed as oT0. The world map was all fog colour, the movies
  lost their chroma (the opening FMV's "tint" was this, not the original).
- The Thor sleeping during a test leaves the game without a surface (nothing starts): wake it first.
- 2026-11-14: second-screen deck with tabs (Auto, Abilities, Map, Items, Key items, Extras, « hides the
  party). Core/Companion.cs adds per enemy: Lv, weak/absorb/immune/half elements, StealableItems,
  DroppableItems; per member: portrait (FF9UIDataTool.AvatarSpriteName), gear, abilities the gear
  teaches with AP (ff9abil); items (icons item{shape}_{color} from IconAtlas), key items; counters
  (steal_no, Frogs, categoryKillCount[Dragon], treasure points, chocographs = gEventGlobal 187..189
  bits, card W/L/D); 9999 damage booster (command 6, BoosterType 3); chocobo and airship on the map.
  Portraits and icons are cut from the player's atlases at runtime (GPU read-back once per atlas) into
  files/worldmap/ui_<Atlas>_<sprite>.png; nothing ships with the app. Reflection lookups are cached;
  gear and counters refresh once a second, item lists only when the inventory changes.

## Download from Steam (from FF7Recomp's handoff part 2)
- Game files → Download / Repair from Steam (SteamFiles.java): JavaSteam depot download of app
  377840's Windows depots, every file SHA-1 checked, intact files kept (resume and repair). The
  import's skip rule (GameInstall.skipped) applies, and the files Memoria replaces are not taken.
- Then Memoria (MemoriaInstall.java): Memoria.Patcher.exe v2026.11.09 from Memoria's GitHub
  release (SHA-256 pinned, cached in files/steam), unpacked as its Program.cs does: trailer
  "MEMORIA\0" + uncompressed size + gzip offset at the end (or within 0x2700..0x2920 of it when
  signed); entries u32 size, i64 ticks, u8 part count, parts (i16 id, high bit = new name: u8
  length + UTF-8), data. "{PLATFORM}" = x64. An existing Memoria.ini is merged (player's values
  kept, new keys added).
- Steam over WebSocket only (JavaSteam's TCP path needs BouncyCastle on the classpath; FF7 #49).
- Test: `am broadcast -a com.ff9recomp.test.STEAM_DOWNLOAD -n com.ff9recomp/.TestControl --es op
  download|memoria|stop|status --es dir ABS` (never the player's game folder). Tested 2026-11-15:
  op memoria gives files identical to a PC install (Assembly-CSharp, Memoria.Scripts SHA-256), the
  ini merge keeps settings. The Steam download itself is not tested: it needs an account that owns FF9 on Steam (the developer has the GOG release).

## GLES capability check (from FF7Recomp's handoff part 2, section 4)
- FF7's three PowerVR/Mali failures cannot happen here: render targets are RGBA8 only
  (SupportsRenderTextureFormat says so), depth is DEPTH24_STENCIL8 (core GLES 3), textures are
  decoded to RGBA8 on the CPU, and movies are Theora (8-bit only; ffmpeg is built with theora
  alone). No GL extension is used.
- What can differ is GL_MAX_TEXTURE_SIZE (GLES 3 promises 2048; the Thor's Adreno has 16384).
  Textures over it are uploaded as a halved copy (Textures.Shrink, same UVs) and logged once.
  The log also shows each new largest texture over 2048: Prima Vista's field 'atlas' is
  2788x2924 with Moguri; Moguri's own PNGs are at most 4096.
- Test switch: files/env.txt, `FF9_TEST_MAX_TEXTURE=1024` (any FF9_TEST_* line is set before the
  engine starts). Tested 2026-11-15: at 1024 the title's 2048x2048 'General Atlas' and two
  screen-sized textures were shrunk and the title drew correctly; a field at 2048 was not
  checked (the test save would not load that run, also with the switch off).

## Movie mods (2K / 4K video packs)
- The catalog's video packs replace StreamingAssets/ma/FMV*.bytes with Ogg Theora at 1920x1440
  (2K) or larger; Memoria finds them in the mod folder (MovieMaterial.Open, TryFindAssetInModOnDisc),
  and the same FFmpeg Theora decoder plays them. The opening is FMV001.
- theora.c decodes with frame + slice threads (thread_count 0) and logs per movie at close:
  "movie WxH: N frames, decode X ms average, Y ms worst, Z over a frame's time".
- Tested 2026-11-15 on the Thor: the 2K pack's FMV001 as a test mod, 1799 of 1800 frames, 0.1 ms
  average on the game thread, none late; 16 FPS counter during movies as with the originals.
- files/env.txt also passes FF9_TRACE_* (FF9_TRACE_MOVIE=1 logs each movie's path and size).

## Long jobs in the background, Pause / Continue (FF7Recomp GitHub #53, its 1.1.13)

- `JobService` (a foreground service, type dataSync, with a partial wake lock) runs the launcher's
  long jobs one at a time: the Steam download, importing the game folder, and moving to or from
  the SD card. Its notification shows the progress and has Pause; a paused or stopped job's
  notification has Continue. The state is static (`running`, `status`, `percent`, `paused`), and
  the launcher reads it.
- The job (its kind and argument) is kept in the launcher's prefs (`job_kind`, `job_arg`) until it
  finishes. A job that was paused, or stopped by Android or by an app update, shows **Continue**
  at the top of Game files, before the "imported" line: a paused import over an older copy is not
  finished.
- Resuming: the Steam download skips files whose SHA-1 already matches; the import and the move
  write `.part` files and rename them, so a file that is there is whole, and both skip those. The
  import keeps a persistable read grant on the picked folder, so Continue can read it after a
  restart; the grant is given back when the job ends or is discarded. Only a continued import
  (`job_ran`) skips files of the right size; a new one copies everything, so importing again
  repairs a damaged file (both from FF7Recomp 1.1.14). Discarding a move deletes its partial copy; discarding a download or an import keeps
  the files.
- The mod queue: `QueueService` keeps the process in the foreground while `DownloadQueue` works.
  Pause stops the running download (its partial archive stays) and is persisted in
  `files/mods/queue.paused`.
- Test API: `STEAM_DOWNLOAD --es op pause|continue|discard|test_memoria|queue_add --es folder
  X|queue_pause|queue_continue|queue_cancel`. `test_memoria` is a JobService job that downloads
  only Memoria, the first step of the Steam download, so it works without Steam.
- Tested on the Thor: Pause at 48%, then `am force-stop`, then the launcher shows Continue, which
  resumes at 51 MB of 87, and the SHA-256 check passes. The queue: Pause, then force-stop, then it
  is still paused after the restart, then Continue resumes it. A move to the SD card wasn't tried
  (the card is full), and neither was the import (it needs the folder picker).

## GitHub issues 8-13 (0.1.4)

- Memoria.ini saved by a file manager or a PC can belong to another app and be read-only to this
  one (adb push reproduces it: owner shell, mode 644). `Settings.writeIni` then writes a new file
  in its place (the folder is the app's). Settings > Memoria > Edit Memoria.ini edits it in place.
- A mod folder copied in by hand (ModDescription.xml, or StreamingAssets / FF9_Data inside) is
  listed on the Mods page, so it can be turned on without editing FolderNames.
- `ReflectionProbe.texture` was null: Memoria's battle Toon/Realism shaders wait for it in
  HonoluluBattleMain.UpdateAmbientLight and read its name (NullReferenceException, issue 13).
  A white texture stands in. Not yet seen in a battle on the Thor.
- Second screen background pure black (the CRT filter over the old dark blue showed lines).
- Resolution 25%.
- Seen, not fixed: a dialog's box goes 1-2 frames before its text when it closes (issue 12):
  DialogAnimator.StartHideDialog shrinks the body sprite and the clip panel's baseClipRegion,
  but the phrase label is not clipped; the Hidden/... clip shaders are all found.
- Debug switches: FF9_TRACE_EXCEPTIONS=1 (every exception as thrown, caught or not),
  FF9_TEST_SAVEUI=1 (the Save/Load screen's state when it changes). Coroutines whose object is
  inactive or destroyed are logged once (TODO lines).
- The Thor's SavedData_ww.dat currently has no saves in slots 1-2 (test_load 1:2 gives ok=False;
  the Load screen shows nothing for those slots): load from Continue (the autosave) instead.

## Load Game froze on a slot's file list (0.1.5, issue 10, Reddit)

SaveLoadUI shows a slot's files inside HonoFading.FadePingPong: FadeIn starts WaitForAnimation
(WaitForSeconds d), then PingPongProcess yields WaitForSeconds d+0.01 and calls FadeOut, which
does nothing while the fade is `busy`. Both came due in the same frame, and coroutines resumed in
the order they started, so FadeOut ran before WaitForAnimation cleared `busy`: its callback (the
one that ends Loading) was dropped and the screen ignored every button. Coroutines now resume in
the order they yielded, as Unity's do. FF9_TEST_SAVE=slot:file saves the game once a field has
been up for 300 frames (0-based, as FF9_LOAD_FILE), for tests that need a save in a slot.

Game files > Saves: Import takes several files or zips at once (SavedData_ww.dat with Memoria's
SavedData_ww_Memoria_*.dat and ExtraSave_N/), putting the current ones in backup-<time>/;
Export writes them all into one zip.

## NGUI clipping (0.1.6, issue 12)

Clipped NGUI panels (dialogs, scroll lists) were drawn unclipped. Two causes: Shader.name gave the
asset's name ("Unlit - Transparent Colored") instead of the ShaderLab name ("Unlit/Transparent
Colored"), so UIDrawCall.CreateMaterial looked for "Hidden/Unlit - Transparent Colored 2", found
nothing in Memoria's ShadersLoader (StreamingAssets/Shaders/Hidden/Unlit/*.txt) and kept the plain
shader; and renderers' scripts never got OnWillRenderObject, where UIDrawCall sets _ClipRange/
_ClipArgs (with the right shader and no values, panels vanished). Object.name now returns the
ShaderLab name for shaders, and the pipeline calls OnWillRenderObject on the visible renderers'
scripts before gathering draws. A closing dialog's text now shrinks with its box.
FF9_TEST_DRAWCALLS=1 logs NGUI's draw calls (panel, shader, clip count, clip vectors) as they change.

## Memoria settings page (0.1.7)

Settings > Memoria settings: Memoria's own options as switches and choices (MemoriaSettings.java),
as its PC launcher has them: shaders, interface, battle, card game, world map camera, autosave,
Memoria cheats. Each choice is a set of Section.Key=value writes; a section with an Enabled key
([Battle], [Hacks], [Shaders]) is turned on when one of its options changes, since Memoria ignores
the section otherwise. A file set by hand to other values shows "Custom". Not here: what
Settings.apply writes at each Play (frame rate, widescreen, skip logos, boosters, speed, fast
dialog, swap confirm, analog walk, volumes). Edit Memoria.ini stays for everything else.

## GitHub issues 6, 12, 14-16 (0.1.8)

- Coroutine timing (Scripting/Coroutines.cs): a coroutine started from a script's Update ran to its
  first `yield return null` and was then resumed in the same frame's coroutine pass. Unity resumes
  it on the next frame. Tetra Master's coin toss switches the coin on, yields, then uses what the
  coin's Start sets; Start had not run, the toss threw and the match stalled (issue 16). Yields made
  outside a pass now wait for the next frame's Update pass.
- AddComponent<SpriteRenderer>() gets a "Sprites/Default" material, as in Unity (Gfx/Renderers.cs).
  Tetra Master's card cursor builds its frames that way; with no material they were never drawn.
  The board/hand QuadMistCursor's SpriteSheet has null sprites in the game files: it shows nothing
  on PC either; the cursor players see is QuadMistCardCursor.
- Music stopped after one play-through (issue 16): Memoria calls Soloud_setLoopStartPoint and
  Soloud_setLoopEndPoint on a voice, never setLooping; its soloud.dll loops a voice given a loop
  start. src/host/soloud_ext.cpp now does too. FF9_TRACE_MUSIC=1 logs the voices every 5 s.
- Menu sounds late or skipped when scrolling (issue 12): SoLoud's miniaudio backend turned Memoria's
  automatic buffer size into 2048 frames (43 ms, sounds start on buffer boundaries); 512 now
  (patches/soloud-android-buffer.sh).
- Naming screen (issue 6): OK in the keyboard box sends "\u0001" + text; TextInput sets the name and
  calls NameSettingUI.OnConfirmButtonClick. Tapping the game's own Confirm selected the name field
  again. FF9_TEST_NAMING no longer reads UIManager.Instance before a field is up (that made a stray
  UIManager whose scenes were never set, and the game stopped at the splash).
- Second screen: GameActivity hides the panels' Presentation in onStop and shows it again in
  onStart (Home left them on the bottom screen). Settings > Screens > Dim the panels in cutscenes.
- Mods copied in by hand (issue 15): ModCatalog.handMod reads the folder's own ModDescription.xml
  for the name, options and the Info page.
- GameInstall.extractRuntime deletes a runtime file it may not write before unpacking (an engine
  DLL pushed over adb is owned by shell).
- FF9_TEST_QUADMIST=opponent: a Tetra Master game 300 frames after a field is up; logs the game's
  state as it changes.
- The Lost Chapters (issue 14) patches the game at run time with HarmonyLib; AccessTools' static
  constructor fails here (MethodInvoker.GetHandler), and the game later dies with signal 11.
  Not supported.
- Mod archives are unpacked by their first bytes (ModDownloader.kind: 7z, zip; rar or a web page
  give a clear error), not by the link: KupoMail's Google Drive link has no ".7z" and the catalog no
  DownloadFormat, so its 7z was read as a zip, nothing came out and the move failed (issue 17, 0.1.9).
- Zip names (issue 66, 0.1.58): "Tradução Português Brasil" keeps its names without the UTF-8 flag,
  in CP850 ("Opcionais/Novos Ícones Curativos"), and ZipInputStream's UTF-8 threw MALFORMED at the
  first one (entry 921 of 1855): the install failed. ModDownloader.unzip reads names as ISO-8859-1
  and ZipNames maps them: Unicode path field 0x7075, else UTF-8 if valid, else CP850 (own table).
  That mod's text replaces English (US): Settings > Language > English (US) to see it.
- Memoria.ini encoding (issue 66, 0.1.59): Memoria (.NET 8) reads/writes Memoria.ini as UTF-8; the
  launcher wrote it as ISO-8859-1, so FolderNames "Tradução Português Brasil" reached Memoria as
  "Tradu��o ..." and the folder was never found (translation off). Settings.iniText/iniLines
  read UTF-8 (Latin-1 fallback for old files, BOM stripped), iniBytes writes UTF-8; every Memoria.ini
  read/write goes through them.

## The Lost Chapters and Harmony (0.1.10, issue 14)

- The mod loads its own 0Harmony.dll (Harmony 2.2.2, net35 build, with MonoMod inside) with
  Assembly.LoadFrom and patches the game at run time (8 patches: IL edits, prefixes, postfixes).
  Native/HarmonyCompat.cs makes that build work on .NET 8 Mono:
  - Assembly.LoadFrom is detoured; a 0Harmony.dll is loaded from a rewritten copy: `call` to
    System.Reflection.MethodBody members becomes `callvirt` (they weren't virtual in .NET 3.5, and
    the base class's stubs throw or return null), and AppDomain.DefineDynamicAssembly (gone) is
    pointed at the static AssemblyBuilder.DefineDynamicAssembly (MemberRef parent and signature
    patched, the AppDomain.CurrentDomain push before each call turned into nops).
  - MethodInvoker.GetHandler is replaced (AccessTools' static constructor passes the null
    Exception.PrepForRemoting; others call through reflection).
  - PatchInfoSerialization.Serialize/Deserialize keep patch lists as objects (BinaryFormatter is
    not supported on Android).
  MonoMod's DynamicMethodDefinition and its detour then work on ARM64 as they are.
  FF9_TEST_HARMONY=path/to/0Harmony.dll patches a test method (prefix, postfix, transpiler,
  re-patch, UnpatchAll) at the title and logs each step.
- The crash: after the mod loads, SIGSEGV is back to SIG_DFL, so the game's ordinary null
  reference in FieldMapActorController.MovePC on the first field killed the process instead of
  becoming a NullReferenceException (the tester's crash happened with every Harmony hook failing,
  too). The host saves Mono's SIGSEGV/SIGBUS handlers after start-up and the engine puts them back
  each frame if they changed (ff9_keep_fault_handlers, Native/FaultHandlers.cs; logs once).
- Debugging switches: FF9_TRACE_CRASH=1 (host: fault address, pc, frame-pointer walk with library
  or managed method names; installed again at the title, ff9_crash_trace), FF9_TRACE_MODCALLS=1
  (each message call into a Memoria.Scripts* assembly, so the last line before a crash names it).
  env.txt only passes FF9_TEST_* and FF9_TRACE_* variables.

## Naming screen with another release's game data (0.1.11, issue 6)

A Galaxy Fold's game data (Bundle scene 8641 behaviours, 5874 resource paths; ours 8794 / 5879)
gives the naming screen's "Name Input Field" a UIInputPSVitaExtension, a class the current
Assembly-CSharp doesn't have: the component was dropped, NameSettingUI.Awake failed (Memoria's own
recovery finds the object but no UIInput), the field stayed empty and no keyboard came. AssetDB.Script
loads a missing "...PSVitaExtension" script class as its base class (UIInput first in its fields),
and SceneLoader gives a UIInput with no label its child UILabel. Not tested on that data (we don't
have it); our data's naming screen is unchanged.

## Sound backend missing from Memoria.ini (0.1.13, issue 20)

- A Memoria.ini with no `[Audio] Backend` line (a short one, from a PC install that only kept
  changed values) left Memoria on its default backend: SdLib (0) in older Memoria, SaXAudio (1) in
  v2026.11.09, neither of which exists on Android. `SoundLib.Awake` threw (EntryPointNotFound),
  `UIManager.OnLevelWasLoaded` then threw at each scene, and the title screen drew with no hand
  cursor and took no input. `GameInstall.configureMemoria` only rewrote an existing `Backend` line.
- `Settings.apply` (every Play) now writes `Backend = 2` (SoLoud) into [Audio], adding it if absent.
- Reproduced on the Thor by deleting the line; with the fix the line comes back on Play and the
  title menu works.

## Field changes leaked every field's assets (0.1.14, issue 16)

- Two crashes (SIGSEGV in the GPU driver's memcpy under glDrawElements, at a field's first frames)
  came with the game at 1.6 and 2.0 GB. FF9 frees each field's runtime textures, meshes and
  materials only through Resources.UnloadUnusedAssets (SceneDirector.ChangeScene), which was a
  stub. FF9_TEST_FIELDS=map,map,...[:frames] (Core/TestLoad.cs) changes fields round and round and
  logs memory: +~40 MB, ~1100 meshes and ~4 textures per change.
- Core/Unloader.cs: candidates (runtime textures, meshes, materials, sprites, render textures not
  temporary or bound, and NAsset copies of file assets) leave the registry and their records drop
  the managed object; a GC with weak handles shows which are still reached. Up to three rounds,
  ~120 ms on the Thor. FF9_TEST_NO_UNLOAD=1 turns it off.
- What kept things alive: Renderer.material's copies of file materials are NAsset records (not
  NMaterial), so they were never candidates, and each held a model's 512x512 render texture. NAsset
  now frees its content's GL objects too (it didn't when destroyed), and Pipeline's variant table
  (keyed by every material ever drawn) drops materials marked Gone.
- The font atlas is held by NFont directly: HideFlags.DontUnloadUnusedAsset.
- 68 changes after: ~70 textures, ~2000 meshes, RSS flat at ~1.25 GB (1.7 GB and climbing at 48
  before). "Error Env Play()" boxes in that test come from warping out of the story's order (shown
  with the unloader off too).

## Imported copy without Memoria's game code (0.1.15, issue 20 again)

- 0.1.13's Backend = 2 didn't help the tester: their Assembly-CSharp.dll is the plain game's (its
  log has the plain game's "40 BundleScene.Awake" line, there is no Memoria.log, and SoundLib
  still chose SdLibAPIWithProLicense), with a Memoria.Prime.dll left beside it (a PC copy whose
  game files Steam put back), so the import's check passed.
- GameInstall.memoriaPatched(): Memoria's Assembly-CSharp.dll has "SdLibAPIWithSoloud", the plain
  game's doesn't (cached by size and time). Without it the copy isn't ready, the status says
  "Memoria missing", and Game files has Install Memoria: JobService.MEMORIA fetches Memoria's
  installer (as the Steam download does) and installs it into the copy, keeping Memoria.ini's
  settings, then configureMemoria.
- Thor: the plain DLL put in place showed the message and button; Install Memoria (1411 files)
  gave back the same Assembly-CSharp.dll byte for byte, and the title took input.

## Select (Active Time Events) and Unity's named buttons (0.1.16, issue 16)

- Input.GetButton/GetButtonDown/GetButtonUp returned false. FF9's Input Manager buttons are named
  after pad buttons ("JoystickButton6"), and HonoInputManager reads its joystick keys through them
  as well as through key codes. Select (Back, joystick button 6) came only by name, so an Active
  Time Event never opened. Named "JoystickButtonN" now reads the pad (FF9_TRACE_BUTTONS=1 logs
  presses asked for by name).
- A press by name counts for the first ask in a frame only: while catching up (a field loading),
  the game runs several update loops in one frame and each saw the press, so one A during the
  Tantalus scene's start went through several lines. With the guard the same presses step through
  the scene exactly as before the change (checked against the old engine on the Thor's autosave in
  that scene); A advances one line, Back does nothing in a dialog. An ATE itself was not reached.

## The panels in the game's font (0.1.17)

- The bottom screen's panels (CompanionView) drew in Android's sans-serif. The engine now copies
  the first font file the game loads (TBUDGoStd-Bold, its text font, 3.5 MB) from the player's
  game files to files/worldmap/game_font.ttf (Text/Fonts.cs ShareWithPanels; written again only
  when its size differs), and the panels switch to it once it is there (checked once a second
  until found). The font is bold already, so the panels' regular and bold text both use it.
- Java's System.getenv doesn't see Os.setenv's variables: the panel builds the folder path from
  GameInstall, as GameActivity does for FF9_WORLDMAP_DIR.

## Get mods: the list scrolls on its own (0.1.18)

- The whole Get mods page was one ScrollView, so the categories went up with the list. Now the
  header and search stay, and the categories and the list are each in their own ScrollView
  (refresh keeps both positions, as the one page ScrollView's was kept). Touch and the d-pad both
  scroll the list only; the focused row is kept in view.
- Testing on the Thor: a tap meant for the list landed on a mod's Install (Alternate Fantasy got
  installed and turned on); its folder, .version and the Memoria.ini change were taken out again.
  Use key events, not taps, on Get mods.

## The battle swirl (0.1.19, issue 24)

The swirl stayed black. Three things, all needed:
- WaitForEndOfFrame coroutines ran after eglSwapBuffers, when the back buffer is undefined (black
  on Adreno): SFX_Rush.CreateScreen's ReadPixels captured black. Player now renders, runs the
  EndOfFrame coroutines, then presents (Render / Present), as Unity does.
- OnRenderImage wasn't supported. SwirlScene's camera has BattleSwirl, whose OnRenderImage calls
  SFX_Rush.PostProcess (Blits through the Rush_RT_ render textures to the screen). RenderCamera
  now draws a camera with image effects into a temporary render texture and passes it through
  them, the last into the camera's own target (lookup cached per script type).
- The swirl and the Event Fader Panel's subtractive fade (FF9Wipe_FadeOutEx(5) in SFX_Rush's
  constructor) step together at 30 fps from Time.deltaTime. _Swirl calls UnloadUnusedAssets as
  the swirl starts; ours takes ~100 ms at once, so the first frame caught up several steps with
  the fade nearly black. Unloader.Run now calls Clock.Resync() (Unity's unload is asynchronous).
- Result on the Thor (FF9_TEST_FIELDS=105,104:400:6 changes fields with SwirlInBlack): the
  captured screen zooms and turns, brightens, then fades to black over ~8 frames at 60 fps (the
  game's own timing). A real battle's swirl was not reached here.
- That short swirl is Memoria.ini's BattleSwirlFrames = 0 (Memoria's default: SFX_Rush starts the
  fade-out at frame 0; the launcher's "Skip the battle swirl" is on). At 115 (PlayStation) the
  same test shows the full swirl, brightening and turning then darkening: SwirlScene to Loading
  4.2 s on the Thor. Issue 24's later "no swirl" with 0.1.23 was this setting.
- FF9_TRACE_FX=1 logs brightness of the camera picture, the Rush textures, the capture, the
  screen after each stage, the cameras, the fader's colours; FF9_TRACE_FX=shots writes the final
  screen of each image-effect frame to files/fx_N.png.

## Battle effects gone in 0.1.19 (0.1.20, issue 25)

- The battle camera has BattleMapCameraController, whose OnRenderImage is PSXTextureMgr.PostBlur
  (a Blit of the picture, keeping a copy for blur effects). Since 0.1.19 ran OnRenderImage, that
  camera drew into a temporary texture, but its OnPostRender (SFX.PostRender -> SFXRender.Render)
  starts with RenderTexture.active = null and drew the effects straight to the screen, which the
  Blit then covered. Unity's null target during such a camera is the camera's own (CameraTarget):
  RenderTargets.CameraTarget now stands in for null while a camera with image effects draws.
- Checked on the Thor with -memoria-battle 336 -memoria-seed 1 (which now gets to the battle: it
  goes through the swirl, which used to stall at the title): Blank's attack shows its hit flash.

## Voice acting: Thread.Start(object) (0.1.21, issues 22, 23, 26)

- KupoMail's voices never played and dialogs raced ahead and stacked. Memoria.log: each line's
  VoicePlayer.StartSound threw InvalidOperationException (ThreadWrongThreadStart): it makes its
  watcher with `new Thread(ThreadStart)` and calls `Start(soundProfile)`. .NET Framework / Unity's
  Mono ignored the argument; .NET 8 throws, before the sound is played. With
  AutoDismissDialogAfterCompletion the dialog then closed at once.
- Native/Compat.cs replaces Thread.Start(object, bool, bool) (the one Start(object) calls) with
  the same steps minus the ThreadStart check (reflection on _startHelper, StartCore).
  FF9_TEST_THREADSTART=1 checks both kinds of thread at startup (both ran on the Thor). Not yet
  played with KupoMail itself.

## Moguri backgrounds in 32-pixel tiles; 30 fps movies (0.1.22, issues 28, 27)

- Issue 28: every field background was scrambled squares, half black. The Moguri Mod from its
  older installer (MoguriFiles, MoguriSoundtrack, MoguriVideo) with `[Graphics] TileSize = 32`:
  its atlas (2924x2992 = 43x44 tiles of 64 + 2 border) was cut in 36-pixel cells. Moguri 9
  (MoguriMain) sets 64 in its own Memoria.ini, which Memoria reads over the main one (the Thor:
  main 32 + MoguriMain's 64 drew right). Settings.tileSize, at each start: an active Moguri
  backgrounds folder without its own TileSize gets 64; 32 comes back when it is off (the pref
  tile_size_64 says the launcher set it).
- Issue 27, 30 fps movies (MoguriVideo) choppy. Two causes, both measured with
  FF9_TRACE_MOVIE (1: draws without a new frame / skipping frames; 2: each draw's target and
  wall time) and FF9_TRACE_PROFILE=n (FF9_PROFILE's name in env.txt; it now logs the slowest scripts and
  the frame's parts):
  - MovieMaterial.Open sets playSpeed = 15 / the movie's fps (0.5 here). With Memoria's VSync on
    the clock adds deltaTime * playSpeed, so it ran at half speed and only the jumps to the
    audio position (66 ms behind) moved it on. Compat replaces MovieMaterial.Load (the same
    steps, then playSpeed 1 unless the FMV fixed-step path, VSync off, is the one used).
  - The opening's field (map 70) has no walkmesh (FieldMap.LoadFieldMap returns before making
    one). With PSXMovementMethod on, MovePC's slope line threw in every frame, inside
    HonoBehaviorSystem's loop over new behaviours, before that list was cleared: the same
    behaviours were added to its main list again each frame (4411, 16072, 27694... every 300
    frames), and the game slowed from 30 fps to 15 through the movie. Compat.FieldTick turns
    PSXMovementMethod off in memory while the field has no walkmesh (or no field map yet).
  - On the Thor, the opening FMV in MoguriVideo: before, 2822 draws in 121 s, 778 without a new
    frame, 755 skipping; after, 3632 draws, 68 and 4, frame time flat. The decoder also shows
    the frame nearest the target now (half a frame ahead), not the last one before it.
- Not answered here: issue 29 (a second Blank after Steiner's attack) with AlternateFantasy and
  BlackCat active.

## Portraits with older Memorias, mod rows on 1240x1080, panels follow the game (0.1.23, issues 32, 30, 31)

- Issue 32, letters instead of portraits on the panels. The reporter's game has Memoria
  2024-08-24 (Memoria.log), which has no FF9UIDataTool.FaceAtlas (added later; it returns the
  status screen portrait's atlas: StatusScene.CharacterDetailPanel child 0, child 0, UISprite).
  Companion.ExportSprite got null and logged "ui sprite Face/faceNN: not in the atlas".
  Companion.StatusFaceAtlas reads that sprite's atlas itself when the property isn't there.
  FF9_TEST_FACE_FALLBACK=1 takes that path on a newer Memoria: on the Thor the exported
  ui_Face_face00/01.png were byte-identical to the ones from FaceAtlas.
  The same report's black bars in the Ice Cavern garden (map 306) are Memoria's: NarrowMapList
  gives that field 320 pixels, so it stays 4:3 on PC too. Its Memoria also skips the 0.1.22
  movie clock ("this Memoria's MovieMaterial differs").
- Issue 30, Mods page on a Retroid Pocket Classic (1240x1080, 320 dpi): the name had a few
  pixels beside the buttons. NameAndButtons (from FF7Recomp's #58) puts the buttons under the
  name when they'd leave it under 200 dp; the buttons are a FlowRow. Checked with test.SCREEN
  1240x1080@320 and at the Thor's own width (unchanged).
- Issue 31, Ayaneo Pocket DS: the game stays on the small (main) screen with Swap screens on.
  Not reproduced: on the Thor the game goes to the second display. FF7Recomp's #49 showed the
  Pocket DS moving the game between screens after it starts. GameActivity now writes the screens
  (id, name, size, flags), the game's display and the swap setting to display.txt, and places
  the panels again when the game is on another display than they were placed for
  (onConfigurationChanged; on the Thor a move recreates the activity, which places them anew).
  Thor: am display move-stack of the game's task to 0 and back: panels followed, game kept going.

## The battle swirl plays on new installs (0.1.24, issue 24)

- Memoria ships BattleSwirlFrames = 0 (skip the swirl); players compared with the game without
  Memoria and took it for a bug. MemoriaInstall.install: when the game had no Memoria.ini (a Steam
  download, or Install Memoria on a game without Memoria), newIniDefaults sets it to 115 (PlayStation,
  Steam). An existing or imported Memoria.ini keeps its value; the launcher's "Skip the battle swirl"
  changes it either way.
- Tested on the Thor with TestControl STEAM_DOWNLOAD op memoria into scratch folders: an empty one
  got 115, one holding a copy of the player's Memoria.ini (0) kept 0. The regex keeps CRLF endings.

## Object lookups slowed with play time (issue 33)

- Registry ids are never reused (Unity's instance ids aren't), and Registry.All walked every id
  ever given out. The reporter's log after ~45 minutes: 40,000 objects, 567,000 ids, unloads
  167 -> 740 ms. Battle scripts call GameObject.Find / FindObjectsOfType every frame
  (HonoluluBattleMain.Update, SceneDirector.Update), and each walked the whole table.
- Registry keeps its records in a list in id order; All walks that (skipping removed ones), and
  Compact drops removed records at the end of each unload and when the list doubles. Not while
  the Unloader has records hidden (Registry.Hiding).
- FF9_TEST_REGISTRY_PAD=n starts with n ids used. Thor, battle 336, FF9_TRACE_PROFILE=120:
  update 3.7 ms per frame unpadded; 6.1 ms with 550000 (HonoluluBattleMain.Update 1.0 -> 2.65,
  SceneDirector.Update 0.8 -> 1.8); 4.0 ms with the fix. FF9_TEST_FIELDS: unloads stay ~110 ms.
- The same report: thermal status 3 (severe) on an S22 Ultra (Snapdragon 8 Gen 1); 18-26 FPS in
  its battle screenshots is probably mostly throttling.

## Heavy battle effects: frame drops during Meteor (issue 33)

- Behemoth's Meteor Counter (battle 957, Memoria) on the Thor went to 14-20 FPS. FF9_TRACE_PROFILE showed
  BattleMapCameraController.OnPostRender at ~50 ms a frame. Meteor plays in Memoria's SFXDataMesh.Runtime
  mode: each frame runs the game's effect plugin (SFX_Update, x86-64 in x64emu) and rebuilds ~16 meshes
  (~200,000 vertices) drawn with Material.SetPass + Graphics.DrawMeshNow.
- Fixed in the engine:
  - Mesh.vertices/triangles recomputed bounds on every set (~14 ms); bounds are now computed when read.
  - NMesh.Upload allocated a new ~800 KB vertex array per upload (12 MB of large objects a frame, 2-3
    full GCs per 30 frames); it now reuses one staging array and its index buffers.
  - GameObject.Find("Battle Camera") scanned every object several times a frame; plain-name lookups are
    cached while the answer is still the first match (GameObjectIcalls.HierarchyVersion, bumped by
    activation changes, renames and reparenting).
  - x64emu: step() and its decode/flag helpers forced inline into the run loop (8.7 -> 7.0 ns per
    instruction). A lazy parity flag made no measurable difference and was not kept.
- Worst 30-frame windows of Meteor on the Thor: 64 ms -> ~25 ms a frame (16 -> ~40 FPS); field and world
  map unchanged (60 FPS). What is left: SFX_Update ~10 ms (~1.3 M guest instructions a frame), Memoria's
  managed mesh building ~5 ms, uploads/draws ~3 ms. Reaching 60 during Meteor would need a faster x64emu
  (pre-decoded or translated code).
- Profiling added (FF9_TRACE_PROFILE): "prof now" (DrawMeshNow bind/upload/draw, vertices, texture uploads,
  ReadPixels), "prof calls" (mesh setters, Material.shader, Camera.main, GameObject.Find and
  OnPostRender's steps, which Native/ProfPostRender.cs splits by replacing it with the same steps),
  "prof sfx plugin" (time in each plugin export, game callbacks, guest instructions; ff9_sfx_prof in
  sfx_plugin.c). simpleperf needs <profileable android:shell="true"/> in a local build.
- FF9_TEST_IMMORTAL=1 holds the party's HP at 9999 in battle, for late-game test battles. Battle+
  (Memoria's Battle Assistance booster) is not enough: btl_para only ignores damage that wouldn't kill.

### The effect plugin's hot loops (src/host/sfx_fast.c)

- SFX_Update runs only on frames where an effect plays; on those (battle 957, 100 rounds, several Meteor
  Counters) it ran ~2.3 M guest instructions in 14.4 ms. FF9_TRACE_X64_HIST (instructions per guest
  address) showed 56% of them in two loops: ClearOTagR at RVA 0x2d60 (4095 ordering-table entries, each
  given the 24-bit address of the one before by searching the plugin's region table: 44%) and the walk
  back along those addresses at 0x1850 (12%).
- Both run as C now: the loop's first instruction becomes D6 <n> (not an x86-64 instruction; x64emu runs
  hook n), and the hook leaves the registers, flags and memory the guest code would, then continues where
  it would. Only if the loop's code bytes hash to the known DLL's; otherwise everything is interpreted.
  FF9_TRACE_X64_CHECK=1 runs each call both ways and compares (over 1 M loop runs on the Thor, including
  Meteor, no difference); FF9_TRACE_X64_SLOW=1 turns the hooks off.
- Same build, hooks off vs on, frames with an effect running: SFX_Update 14.4 -> 9.9 ms, the frame
  29.5 -> 25.6 ms; the 20 worst frames 43 -> 41 ms.
- Tried and not kept: a decoded-instruction cache (each common instruction decoded once into a 48-byte
  record, run from it after). It matched the interpreter on 940 M instructions but was no faster: with
  simpleperf, 30% of x64_run went to the load of the cache record (the records don't fit the CPU caches
  the way the few KB of hot guest code bytes do) and 16% to the dispatch branch. The interpreter's time
  is dispatch and state traffic, not decoding. What's left is spread out: the plugin's effect-script
  dispatcher (0xe250 and its handlers), the GTE-style vertex transform (0x3e80), and more; the next real
  step is translating guest code to ARM64.

### Translating the plugin to ARM64 (src/host/x64jit.c)

- The player's plugin DLL is translated on the device as it runs: each basic block, the first time
  it's reached, becomes ARM64 code (32 MB of RWX memory; if mmap refuses it the interpreter runs as
  before). Nothing translated is stored or shipped.
- Guest registers stay in X64Cpu (loaded/stored per instruction); in a block the five flags live in
  w20-w24 and a flag is only computed when a later instruction or the block's end can read it.
  Translated: moves, ALU (not adc/sbb), test, inc/dec, imul, shifts (when their flags are dead),
  cmov/setcc, push/pop, jcc/jmp, call/ret inside the image, cbw/cwd. A block stops before anything
  else (SSE, string ops, prefixes, indirect call/jmp, the D6 hooks) and the interpreter runs it:
  ~21 K of ~2.4 M instructions per update on battle 957.
- FF9_TRACE_X64_JITCHECK=1 replays every block in the interpreter from the same state (its memory
  writes undone) and compares registers, flags, rip and written memory: 209 M blocks over a 90-round
  battle 957 (six Meteor Counters) and 124 M more in battles 568, 922, 940 and 950, no difference.
  FF9_TRACE_X64_NOJIT=1 turns it off; FF9_TRACE_X64_JITSTATS reports coverage.
- Battle 957, 100 rounds, same build, interpreter vs translated, frames with an effect running:
  SFX_Update 10.1 -> 3.2 ms (4.0 -> 1.4 ns per guest instruction), frame 25.8 -> 19.7 ms, the 20 worst
  frames 40 -> 30 ms. What's left of those frames is mostly managed code (Memoria's mesh building,
  our uploads and draws). More from the translator (blocks jumping straight to each other, guest
  registers kept in host registers) could save about another 1.5 ms there.

## Battle smear; a mod's sound backend (0.1.28, issues 33, 38, 35)

- Issues 33/38, smeared doors and spell effects that stayed in battle: the Battle Camera clears
  depth only and has an image effect (BattleMapCameraController.OnRenderImage, PostBlur), so since
  0.1.19 it drew into a pooled temporary texture holding an old frame. Where the battle scene draws
  nothing (a doorway, the opening above Prima Vista's stairs, above the walls) old frames showed
  through and moving things left trails. Unity gives a camera that doesn't clear colour the
  target's current picture: Pipeline.RenderCamera now copies the target (or the screen) into the
  temporary texture first (glBlitFramebuffer). Thor, battle 336: white spikes left in the opening
  above the stairs before, clean black after; 59 FPS.
- Issue 35, Ferny Fantasy IX: no cursor at the title. Memoria reads each active mod's Memoria.ini
  over the main one, and that mod's sets [Audio] Backend = 1 (SaXAudio), so SoundLib.Awake threw
  as in issue 20. Compat replaces Configuration.Audio.Backend's getter with 2 (SoLoud) and logs
  "sound backend: ... asks for N" once. Thor: a scratch mod folder with Backend = 1 in its
  Memoria.ini, then the title with its cursor, moving with the pad, no SoundLib exception.

## Font choice (0.1.29, issue 36)

- Memoria's [Font]: Enabled = 0 is the game's font. Its launcher's "Use PSX font" sets Enabled = 1,
  Names = "Alexandria", "Garnet": EncryptFontManager.SetDefaultFont takes Names[0] from Memoria's
  own font bundle (EmbeddedAsset/FA), which already worked here. Any other name must be an OS font
  (Font.GetOSInstalledFontNames, then Font.CreateDynamicFontFromOSFont).
- Text/Fonts.cs: the OS fonts are files/fonts (the player's, next to the game folder),
  /system/fonts and /product/fonts, .ttf and .otf, each named by its file name without the
  extension. Internal_CreateDynamicFont loads the first of the names found there (FontFile reads
  glyf and CFF); otherwise it borrows the first loaded font's outlines as before.
- Launcher: Memoria settings > Interface > Font (MemoriaSettings.fontOpt): the game's, PlayStation,
  then FontList.java's fonts (outlines and a cmap with 'A' and 'a': no colour emoji, no fonts
  without Latin letters). A row with more than 6 choices opens a list.
- MemoriaSettings.apply turned a section's Enabled back to 1 after a choice set it to 0; a choice
  that sets Enabled itself now keeps it.
- Tested on the Thor: PlayStation font, ComingSoon from /system/fonts and a copy in files/fonts
  draw the battle menu (-memoria-battle 336); the list opens on the current font, and the game's /
  PlayStation choices write Memoria's values.

## Language, stretched picture, portrait (0.1.30, issues 4, 32, 2, 8)

- Language (Settings > Language): the game keeps its language in its system save data
  (SettingsState.ReadSystemData: metaData.SelectedLanguage; PlayerPrefs "Language" is only written
  after). Memoria's [VoiceActing] ForceLanguage overrides it, but Memoria reads no key of a section
  whose Enabled is 0 (and turning voice acting on changes how dialogs close). The launcher keeps
  "language" (-1, or 0-6: US UK JP GR FR IT ES); GameActivity passes FF9_LANGUAGE; the engine
  (Native/Compat.LanguageTick, end of the first frame) sets Configuration.VoiceActing.ForceLanguage
  before GUIManager.Awake reads the system data. Tested: Español gives the Spanish title
  (CONTINUAR, ES); back to "As chosen on the title screen" gives English again.
- Picture (Settings > Display > Picture): 1 stretches narrow areas: Memoria's PSXCameraAspect
  narrows the field camera's Camera.rect (NarrowMapList fields; 4:3 without widescreen); with
  FF9_STRETCH the pipeline draws a full-height camera at least half wide across the whole width,
  keeping its projection (Aspect from its rect). 2 also renders 16:9 on wider screens and lets the
  display stretch it (GameActivity: setFixedSize from the view's layout, with Resolution).
  Battles already fill a 2316x1080 screen; fields with narrow cameras did not. Tested with
  wm size 2316x1080 in Baku's room (narrow): both fill; speech bubbles still point at the speaker.
- Portrait (Settings > Display): FF7Recomp's layout. SENSOR_PORTRAIT; while the window is tall the
  game is a 16:9 strip on top (GameFrame), CompanionView under it (weight 2), the pad under that
  (weight 3); sideways it is the usual layout. The second-screen Presentation is not used. The
  Thor's main screen never turns upright (wm size and user-rotation don't change it); tested in a
  tall multi-window (am start --windowingMode 6): the layout came up, 60 FPS, panels with
  portraits, the pad's Down moved the battle cursor (a press of 150 ms; adb's tap is too short).

## On-screen right stick, L3 and R3 (0.1.33, as FF7Recomp's GitHub #62)

- Settings > On-screen controls > Size and layout: "Right stick, L3 and R3" (pref `touch_extra`,
  off by default; TestControl SET `--ez touch_extra true`). TouchControls adds L3 / R3 under
  SELECT / START (XInput 0x40 / 0x80: Unity joystick buttons 8 / 9, Memoria's L3BindCheat /
  R3BindCheat) and an analog stick above the face buttons, a fifth draggable group (the layout
  string's optional fifth offset, so older layouts still load). The finger that lands on the
  stick holds it until it lifts; the knob goes out as RX/RY (±32767, Y up), used by GameActivity
  while the real right stick is centred (Memoria's world map camera, [AnalogControl] RightStickCamera).
- Tested on the Thor (touch_controls 1, touch_extra true, world map save 1:2): the stick, L3 and R3
  show; dragging the stick turns the world map camera, which stops when the finger lifts (the knob
  re-centres). L3's high speed mode had no visible effect to measure; its bit takes the same path
  as the other on-screen buttons.

## On-screen BOOST button (0.1.34, GitHub #44)

- Phones have no bottom screen, so the Extras page's booster buttons weren't reachable in
  landscape. TouchControls has a BOOST pill under START (under R3 with the extras; part of the
  START group for the layout editor). It opens a row at the top middle: High speed, No battles,
  Battle assist, 9999 damage, each with ON/OFF read from the companion state (`speed`, `noenc`,
  `bplus`, `dmg`, refreshed every 0.5 s while open). A tap sends CompanionView's command
  (GameActivity.commandFromPanel 1/4/5/6, engine Core/Companion.cs RunCommands); BOOST again closes
  it. Fingers on BOOST or the row press no pad button (BOOST is bit 22, masked off).
- Tested on the Thor (touch_controls 1, world map save 1:2): the row opens, High speed and 9999
  damage turn on and off (log "panel: booster HighSpeedMode on/off", "Attack9999 on/off", the
  pills turn gold), BOOST closes the row, and Y still opens the menu.
- 0.1.57 (GitHub #64): the row only fit between L1 and R1 on wide screens; on the Galaxy Z Fold's
  inner screen (2160x1856, unit = min(w,h)/8 so only ~9.3 units wide) the boxes were squeezed to
  ~0.5 units and the names overlapped. BoostLayout (no Android types) now picks, after the groups'
  offsets are applied: the top row when every box can be at least the widest name + 0.3 units
  without touching a shown button; else a row at SELECT/START height between them; else two by
  two there. Checked on the PC with the button geometry of place() for the Fold (2x2), the Thor
  and a 20:9 phone (top row, as before), 4:3 (low row) and with the extras and other sizes: no
  box overlaps a button or another box. Not seen on a device.

## Steam Cloud Upload goes to Steam at once (0.1.35, GitHub #21)

- GameActivity watches the Cloud folder (FileObserver CLOSE_WRITE, not MOVED_TO: the sync's own
  download is a rename) when Steam Cloud saves are on and Game files > Saves > "Upload to Steam
  right away" (pref `cloud_upload_now`, default true) is ticked. When the engine's Upload writes
  FF9_CloudSaveFile_ww.sav (or _jp), a thread in the game's process runs SteamFiles.syncCloud,
  with toasts: "Sending your Cloud save to Steam...", then "Your Cloud save is on Steam.", or why
  not (offline, or the error; the launcher's sync after the game is the safety net). A second
  write while sending sends once more afterwards. With the option off nothing is watched.
- Tested on the Thor, signed in to a Steam account that doesn't own FF9 (ownership ticket
  AccessDenied for 377840), so nothing could reach Steam: writing the Cloud file into the folder
  started the watcher, showed the first toast, and logged the sync's "does not own" failure and
  its toast. With the option off, the same write started nothing. A real Upload to Steam with an
  owning account is untested.
- Why Upload was greyed out on the Thor (looked into after the release): not a bug. The Cloud
  menu opens with "Connecting to server...", then (no Cloud file yet) "No saved data in cloud."
  for 1.5 s (CloudUI.DisplayCorruptAccessDialog, LastErrno 7 CloudFileNotFound), then the
  buttons. Upload sends the slot saves: WinIosAndrSharedDataSerializer.LoadCloudSyncPreview reads
  only the latest slot (SharedDataBytesStorage.GetLatestSlotAndSave), and CloudUI.CheckData
  enables Upload only when that preview exists. The Thor's saves have no slot save (only
  Memoria's autosave, at the start of the game before the first moogle; Load Game's folders don't
  open), so LatestSlot is -1 and Upload stays grey, as on the PC. Pressing the real Upload needs
  a slot save first.

## Ability > Equip and Key items lists drew empty (0.1.36, GitHub #45)

- Symptom: Ability > Equip showed an empty box (scroll arrows and the cursor in the bottom-right
  corner, AP stars in Info); Item > Key the same. Use, Item > Use and battle lists were fine.
- Cause: Memoria's interface options (MenuAbilityRowCount 9, MenuItemRowCount 12) resize these
  lists with GOSubPanel.ChangeDims while their panels are still inactive. The list then fills on
  its first SetActive(true): RecycleListPopulator.InitTableView builds the rows and calls
  Invoke("RepositionList", 0). The engine ran that invoke the same frame, after Update, but the
  newly activated UITable/UIScrollView only got Start the next frame, and UITable.Start's own
  Reposition laid the rows out again, off the clipped panel (no draw calls for its SubPanel).
- Unity queues Start for behaviours enabled during Update on the delayed-call queue ahead of
  Invoke and yield-null coroutines, so it runs that frame before them and before LateUpdate.
  Player.Frame now runs RunStarts again after Update, before the invokes.
- Tested on the Thor: Ability > Equip (Zidane, 3 columns of 9 rows), Item > Key, Item > Use,
  battles 336 and 73 (command menu, item list), field and world map.

## On-screen left stick (0.1.37, GitHub #44)

- Settings > On-screen controls > Size and layout: "Left stick instead of the D-pad" (pref
  `touch_left_stick`, off by default; TestControl SET `--ez touch_left_stick true`). TouchControls
  draws a knob in the D-pad's ring; the finger that lands on it holds it until it lifts, and the
  knob goes out as LX/LY (Listener.pad now carries lx/ly), used by GameActivity while the real left
  stick is centred. Same group as the D-pad in the layout editor.
- Tested on the Thor (touch_controls 1, world map save 1:2): a full push left runs and the knob
  re-centres on release (he stops), a light push moves the knob part way, and in the menu two
  short pushes down moved the cursor (with the menu's own hold repeat, Item to Card). With the
  option off the D-pad still draws and lights the pressed arrow.

## Start queue after menus; touch vibration (0.1.38, GitHub #47, #44)

- #47, the game slower after the Ability menu: behaviours enabled while their object was then
  deactivated before Start (the menus' rows and panels) stayed in Player.pendingStart for the rest
  of the session, and RunStarts sorted and walked that queue twice a frame. Thor, world map save
  1:2, FF9_TRACE_PROFILE=120: "waiting to start" 284 -> 1008 after Ability > Equip, logic 6.10 ->
  8.5 ms in the menu and 6.54 ms after it. RunStarts now drops entries that can't run (Awaken
  queues them again on enable/activation) and destroyed behaviours leave the queue
  (Player.Forget). After: waiting 4 -> 2 -> 0, logic 5.9 -> 7.6 in the menu -> 6.0 after; battle
  336 fine. The reporter's own sharper slowdown didn't reproduce with this save.
- #44: Settings > On-screen controls > Size and layout: "Vibrate when a button is pressed" (pref
  `touch_vibrate`, on by default; TestControl SET `--ez touch_vibrate false`) turns off the
  touch controls' haptic feedback (setHapticFeedbackEnabled).

## Second-screen panels blank with some saves (0.1.39, GitHub #49, #46)

- Companion.Build's `ready` needed party.member[0]: a party whose first slot is empty (Zidane
  alone in Lindblum in slot 2; Dagger and Zidane at Dali with Vivi's slot empty) kept "ready" 0,
  so the panels stayed black and ignored touch for as long as that party lasted (it looked
  tied to imported saves). Now any member counts. Both reporters' saves on the Thor: black on
  0.1.38, panels on 0.1.39.

## Stretch everything on screens squarer than 4:3 (0.1.40, GitHub #50)

- The Retroid Pocket Classic (and the Thor's bottom screen) is 1240x1080. Without widescreen the
  field, world map and battle cameras get a full-width rect with y 0.10, height 0.80 (106 pixels of
  black above and below); the stretch only handled narrow (pillarboxed) rects, so no setting
  changed anything. Pipeline.StretchShort: with FF9_STRETCH 2, a full-width rect at least half the
  height is drawn over the whole height, also into a texture the size of the screen (WorldCamera
  and Battle Camera draw into one first). Option 1 stays sideways-only.
- Testing on the Thor: FF9_TEST_SURFACE=1240x1080 in files/env.txt makes GameActivity give the
  game a 1240x1080 buffer (shown stretched on the 16:9 screen); FF9_TRACE_CAMRECT=1 logs each
  camera's rect and the area it was drawn to. Field (1:1), world map (1:2) and battle 336 filled;
  the Mognet dialog and battle menus sit where they should.

## Menus and fades fill squarer screens too; Select+R2 high speed (0.1.41, GitHub #50, #51)

- With 0.1.40's Stretch everything at 1240x1080 the field filled, but the UI (main menu, the pause
  dim, the fade between fields) kept bars: the UI Camera covers the whole screen (rect 0,0,1,1,
  ortho 1), and the game fits its 1600x1100 UI canvas to the width on screens squarer than that,
  centred (852 of 1080 pixels at 1240x1080, measured in the reporter's and the Thor's shots).
  Pipeline.StretchUi scales the UI Camera's projection vertically by 1080/852 with FF9_STRETCH 2
  (only when the canvas is shorter than the screen, so 16:9 screens are unchanged).
  FF9_TRACE_CAMRECT now also logs ortho size and depth.
- Tested on the Thor with FF9_TEST_SURFACE=1240x1080: the menu, the pause dim and a field-exit
  fade cover the whole height; field 1:1 and battle 336 still fill.
- Select+R2 toggles the High Speed booster (GameActivity.send, companion command 1) for devices
  without L3 (Retroid Pocket Classic). L2/R2 that come as key events (digital triggers) now reach
  the game as a full pull. Settings shows a Hotkeys list. Tested: `input keycombination
  KEYCODE_BUTTON_SELECT KEYCODE_BUTTON_R2` logs "panel: booster HighSpeedMode on", then off.

## Menu sounds restart on every press (0.1.44, GitHub #48)

- The game keeps one sound per effect: SoundPlayer.StaticCreateSound returns early while the
  profile's SoundID still exists (SoundCtrl_IsExist), and SoundCtrl_Start is called on that same
  voice again. Memoria's SaXAudio backend (PC) restarts it (SaXAudio.StartAtTime). Its SoLoud one
  only unpauses it, a no-op for a voice that is playing, so the cursor sound (103, se000001, about
  0.27 s) ran to its end and presses in between made no sound.
- Compat.SoloudStart replaces SdLibAPIWithSoloud.SdSoundSystem_SoundCtrl_Start with the same steps
  (other voices of the sound that just started stop; with two or more playing, the oldest fades),
  and seeks a voice that is already playing back to the start (or the offset asked for).
- FF9_TRACE_SFX=1 logs, each frame they change, the effect voices with stream time and position.
- Tested on the Thor's title menu: three fast Downs moved the cursor twice and gave one sound before,
  two moves and two sounds after (the position goes back to 0 on the second press).

## Destroyed behaviours leave the update list in one pass (0.1.45, GitHub #47)

- #47 follow-up: L1/R1 to the next character in Ability (Use/Equip) hitched. Thor, world map save
  1:2, FF9_TRACE_PROFILE=30: each switch rebuilds the ability rows (~4,300 objects created and as
  many destroyed) and one frame took 345-498 ms; "destroy" alone was ~120 ms of it. Player.Forget
  did Behaviours.Remove (a linear search of ~10,500) for each destroyed behaviour, and Awaken a
  pendingStart.Contains for each new one.
- Now Forget marks the behaviour in a set and the list drops marked ones in one RemoveAll the next
  time Player.Behaviours is read (order kept); AddBehaviour appends to the list directly. The Start
  queue has a HashSet beside it for membership.
- After: destroy ~0.06 ms per 30-frame window, switches 77-117 ms. What is left is creating the
  rows (UIKeyTrigger.Update, RecycleListPopulator.RepositionList, coroutines). Equip's own L1/R1
  stayed at 60 FPS before and after; battle 336 ran normally.

## One select sound when a spell list opens (0.1.46, GitHub #53)

- A on Blk Mag plays the select sound (103, se000001) in BattleHUD.OnKeyConfirm; building the
  ability list makes that frame ~100 ms long, and on the next frame the list's cursor
  (ButtonGroupState.ActiveButtonChanged) plays 103 again. Since 0.1.44 a second start restarts the
  voice, heard as a double beep (before, it was a no-op).
- Compat.SoloudStart keeps a voice playing when it is started again within 2 game frames of its
  last start (FF9_TEST_SFX_RESTART_FRAMES). Frames, not sound time: the long frame had already
  played 96-117 ms of the sound.
- FF9_TRACE_SFX=1 also logs each start (`sfx start <handle> ... again= f<frame> t=`).
- Thor, battle 336 with `-memoria-party 1`: both Blk Mag opens logged the second start one frame
  later as kept; command-menu cursor taps 13-14 frames apart still restart (#48 unchanged).

## Side by side layout (0.1.47, FF7Recomp 1.1.35/1.1.36 parity)

- Settings > Display > "Side by side (wide screens)" (`side`) and "Side by side: panels on the left"
  (`side_left`). On a window wider than tall, GameActivity.arrangeSide puts the game frame (GameFrame
  `side`: the picture's shape, 16:9 with Widescreen on, 4:3 off, as tall as the window and at most
  75% of the width, centred) beside the CompanionView. Held upright it is Portrait's layout. The
  second-screen Presentation is not shown while it is on.
- The panels' header has a hide button on the edge next to the game. It hides them (GameFrame
  `sideFull`), and a 30x76 dp tab at that screen edge (ShowTab) brings them back. Only visibility and
  the frame's measured size change: the SurfaceView is never re-parented, so the game runs on and the
  surface resizes (log: `window back: 1920x1080` / `1440x810`). The state is the launcher pref
  `side_hidden`, read when the game starts.
- CompanionView.narrow() (width < 0.8 x height): u = min(H/1500, W/620); header in two rows (place and
  book, then time and gil), tabs 3+3 with the party toggle (▴/▾), the party cards above the details
  (as many as the party has, up to half the column), deck 3+3, items in one column, the Extras
  boosters one under another.
- The on-screen pad lies over the game frame, not the panels (FF7's lies over the whole window as
  pass-through; here it covered the panels' tabs and deck), and over the whole window while they are
  hidden.
- adb: TestControl SET takes `side`, `side_left`, `side_hidden`. Thor (1920x1080, widescreen), battle
  336: right and left, hide/show mid-battle (the battle kept running), started hidden, the usual
  layout unchanged, touch controls Always (panel taps reach the panels, the D-pad moves the game's
  cursor). Game surface 60 fps steady (SurfaceFlinger --latency) and the play clock kept real time
  in both layouts.

## A reopened list scrolls to its cursor (0.1.51, GitHub #57)

- Battle ability list, cursor on row 7, cancel, reopen: cursor on row 7 but the box showed rows 0-4.
  `JumpToIndex` Invokes `RepositionList`, then the ActiveGroup setter enables the new rows; the row's
  `UIKeyNavigation.Start` selects it and begins the SpringPanel, which `RepositionList` stops. 0.1.36
  ran every Start before every Invoke, so the spring died at the top of the list.
- Start (`StartSeq`, taken when enabled) and due Invokes now run in call order after Update. The
  table's Start still comes before the Invoke (#45). Whether Unity orders them so is not known; no PC
  comparison was made.
- Thor, `-memoria-battle 336 -memoria-party 2`, `FF9_TRACE_LIST=1` (cursor row, IN/OUT of the clip,
  spring): old order left rows 7, 8 and 10 OUT; new order IN within two frames on 12 of 12 reopens.
  The last row (15) reopens at row 0 in both orders. Env.txt only takes FF9_TEST_*/FF9_TRACE_*.
- With the shared test save the list takes another path: each reopen puts the cursor one row lower
  (7 -> 8 -> 9; seen on 0.1.50 too), in the box. Cause unknown.
- Not the cause of #57's missing Shell, which hasn't been reproduced.

## Button remapping, busy Steam servers, dry run (FF8Recomp parity)

- `ButtonMap`: Settings > Buttons, launcher pref `button_map` (a permutation of 12 buttons, L3/R3
  included), applied in `GameActivity.send` to the controller only (key triggers included). The Select
  combos see the mapped buttons; hotkeys are taken from the key code before it; Memoria's Swap confirm
  and cancel comes after it. adb: SET `button_map`; PAD with `--ez physical true` goes through it.
- Steam chunks: 10 tries, each on the next server, pauses 1 s to 30 s; Pause ends the wait.
- `files/steam/dry-run`: achievements are logged, not sent, and stay waiting.
- Checked, nothing to do: Android 16's Java heap at 0x02000000 (lowmem.cpp uses MAP_FIXED_NOREPLACE
  from 0x10000000 up; x64jit.c and sfx_plugin.c map anywhere).

## Frame generation (src/framegen, libff9fg.so; FF8Recomp #8)

- lsfg-vk's engine (Vulkan 1.3 device of its own) on the player's Lossless.dll (`files/framegen`, never
  shipped). `tools/build_framegen.sh` pins and patches it. Loaded only with Frame rate Original and the
  option on (`FF9_FRAMEGEN`); the smooth rates never start it.
- The engine's thread draws to a pbuffer; a frame goes to a texture (shared context) and a thread of the
  library owns the window: AHardwareBuffers in, engine, made frames and the real one swapped with
  `eglPresentationTimeANDROID`. Made on the game's thread, one frame (17 ms) halved a 30 fps field.
- The window asks for 8 buffers (ANativeWindow perform, no NDK call): with the usual number the swaps wait.
- No more are made than fit the game's target frame rate (a slow moment kept a field at 15), one is left
  out while frames are late, and `k_lead` (15 ms) is what the compositor wants before a refresh.
- Movies are passed through (`ff9_movie_recent`).
- Thor, Adreno 740, 1080p: field 30 + 29 a second, 52 ms after; battle 336 15 + 45, 104 ms; title 60 + 0;
  opening movie 15. SurfaceFlinger --latency: a new frame nearly every refresh. Sleep/resume works.
  `FF9_TRACE_FRAMEGEN=1` in env.txt logs each frame. Other GPUs, stretch and swapped screens: not tested.

## The launcher menu follows the cursor at once (0.1.53, GitHub #59)
- A command's focus listener built its page inside the d-pad key event: every bundle header was
  checked 2-3 times, Android was asked how the game last closed, and Get mods built every row.
- Now `openSoon` moves the cursor and the page is built 120 ms after it rests (`buildWaitingPage`);
  going right first builds it at once (`flushPage`). `checkGame` keeps the game's state until
  `refresh()`, Game files or a job. Get mods builds 12 rows, then 4 per frame; ModDescription.xml is
  parsed once per file version. logcat `FF9Launcher: page X built in N ms`.

## Battle results screen (checked 2026-11-24)

- The README said it was clipped at the left in widescreen. Not so on 0.1.53: EXP/AP, level up, items
  and gil pages are centred at 1920x1080, and at FF9_TEST_SURFACE=2400x1080 and 1240x1080. Which
  change fixed it wasn't looked into.
- FF9_TEST_IMMORTAL=2 also holds the enemies at 1 HP (`-memoria-battle 1 -memoria-seed 1`: two A presses
  win it and end on the results screen).

## Lists scrolled by their discarded rows; second-screen spacing (0.1.54, GitHub #61, #62)

- Battle ability lists opened on the previous list's row (Wht Mag row 5, cancel, Summon: row 5), or
  blank. `RefreshPool` Destroys the old rows, which live to the end of the frame. They are first in
  ButtonGroupList, so the ActiveGroup setter took the old list's cursor row, and one that had not
  started yet got Start, was selected at its place below the new rows and began a SpringPanel there
  (trace: `row=0 OUT y=-635 spring=540`). Since 0.1.51 RepositionList no longer stops that scroll.
- Object.Destroy deactivates a GameObject with a RecycleListItem at once (FF9_TEST_KEEPROWS=1: as
  before). Whether the PC game shows the old cursor row is not known.
- Thor, battle 336 `-memoria-party 2`, Garnet's spells at AP 0: with KEEPROWS, 4 of 4 Summon opens
  from row 5, 12, 15, 9 started wrong (row 5, or the discarded row for a frame); without, row 0 each
  time, and the row is kept after a target is cancelled. The fully blank list was not caught. Item
  lists, Item L1/R1, Key, Ability > Use/Equip checked.
- CompanionView's enemy list (two or more enemies): Steal/Drops drew over the 36-high chips and the
  names began 80 units in, narrower than "Drops" in the game's font; both are measured now.

## Field layers at the same depth (0.1.55, GitHub #63)

- Cleyra's trunk (maps 1009, 1015, 1017): the sky covered the tree and the ground. Those fields have
  two full background layers at depth 4080, and ties were drawn in creation order, so the later one
  ended on top. The earlier layer must be on top (as with the PSX's ordering table, which draws the
  last primitive added first). Pipeline: field layers (PSX/FieldMap_Abr*) tie in reverse creation
  order. FF9_TEST_LAYERTIES=1 is the old order.
- About 320 of 875 field backgrounds have some overlapping tiles at equal depth. Thor, old against
  new order (FF9_TEST_FIELDS, screenrecord): 1009, 1015, 1017, 1050 and 2850 broken before, right
  now; 500, 607, 116, 657, 52, 614, 2403, 1464, 855, 1604, 2909, 2700, 1151, 658, 2303, 905 no
  damage seen. A sideways shift in 2303 comes and goes in both orders (not looked into).

## The panels over the game on one screen; any on-screen button can be hidden (0.1.56, as FF7Recomp's #87 and #88)

- PanelButton.Layer wraps the game's frame when `panel_button` or `panel_key` is on, in the usual layout, while no second screen shows
  the panels (swapped screens: CompanionHostActivity, or it is starting). The panels (CompanionView) are in the window only while open:
  the header's arrow or a tap (not a drag, not on an on-screen control) on the game beside them closes them. arrange() takes the layer apart.
- Controls > Open the panels with: Off, Start, L3, R3 (GameActivity.panelKey, after Settings > Buttons; a hotkey's button is taken
  before). Acts when let go; the game does not get it. With Select or the other stick's button held it passes. Also hides and shows
  Side by side's panels.
- `touch_hidden` (names separated by commas, TouchControls.NAMES; FF9 has BOOST too): hidden buttons are neither drawn nor pressed.
- Before a game is under way the panels are blank but for the hide button (CompanionView.hideButton), in Side by side too.

## Voice acting boost (0.1.60, GitHub #23)

- Memoria plays a voice mod's line (KupoMail) at Configuration.VoiceActing.Volume / 100 (VoicePlayer.get_Volume; [VoiceActing]
  Volume and the in-game Config slider, at most 100), so under loud music it could not be made louder. Settings > Sound > Voice
  acting boost (Off, 125-300%) passes FF9_VOICE_BOOST; Native/Compat.InstallVoiceBoost replaces VoicePlayer.get_Volume with the
  same value times the boost. SoLoud's SoundCtrl_SetVolume takes up to 5; music and effects are unchanged.
- Battle-start bars (same issue, Galaxy Fold inner screen): on a screen squarer than the picture, the field and battle cameras
  leave bars above and below that only the UI Camera (clear Depth) covers; the swirl's Blit filled the whole screen and its
  leftovers stayed in the bars while the battle loaded. Pipeline.RenderFrame now clears the whole screen to black first
  (FF9_TEST_NO_FRAME_CLEAR=1 turns it off for comparing).
- Tested on the Thor (FF9_TEST_SURFACE=2160x1856, FF9_TEST_FIELDS=52,53:300:6 from Baku's hideout, screenrecord): the clear
  alone did NOT fix it. The swirl camera (SwirlScene's 'Main Camera', rect 0,172 2160x1512) has BattleSwirl as an image effect;
  Pipeline.RenderCamera gave it a screen-sized texture and its last Blit to the screen covered the whole screen, so the
  swirl picture was drawn stretched over the bars, where the fade to black doesn't reach (the bars stayed bright while the
  middle went dark). Unity gives a camera with a smaller rect a source the size of that rect and draws the last effect into
  the rect. RenderCamera now does the same when the camera draws to the screen and its rect (after Stretch) is smaller:
  the camera renders into a rect-sized texture with its rect set to the whole texture, CopyColour copies from the rect,
  and RenderTargets.ScreenRect makes "the screen" that rect while the last effect draws. Measured (top and bottom bars,
  frames with an average over 20): 0 of 2233 with it, 112 of 2242 with FF9_TEST_FX_FULLSCREEN=1 (the old way). The battle
  camera (BattleMapCameraController effect) takes the same path on that surface: battle 336 and an enemy attack drew right,
  bars black. On the Thor's own screen the 4:3 fields' swirl now stays between the side bars too.
- Voice boost: with Voice acting boost 200%, ff9.log says "voice boost: voices at 200% of Memoria's voice volume". Not heard
  with a voice mod (none on the Thor).

## FF7Recomp 1.1.64 features (0.1.60)
- Touch: Left stick Off / Above the D-pad / In its place ("touch_lstick" 0/2/1; "touch_left_stick" kept in step for #44's
  older setting), floating sticks with an area per side, one-by-one buttons (the layout's "I:" part), snap grid. Settings >
  Controls: Vibrate when pressed (Haptics: System / Always / Off; the old "touch_vibrate" off becomes Off) and Hide the touch
  controls after (Never / 3 / 5 / 10 s). Checked on the Thor: the editor, one-by-one R1 with the grid, the fade after 3 s and
  a touch bringing the pad back in a field. Walking with the new left stick in a field was not tried.
- Mods: an option's PreviewFile (inside the installed mod's folder; 145 of the catalog's 359 options have one) under it, of a
  group only the chosen one's; checked with Cursors Mod (Hand, then Dagger). Get mods > Latest (newest ReleaseDate first,
  the date first in the row) and Updates (only with updates); the gold dot beside Mods and Get mods. No mod had an update on
  the Thor, so the dot and Updates were not seen.
- Not ported: FFNx's Advanced lighting (FF9's counterpart is Memoria's Realism/Toon shaders, already in Memoria settings);
  hold-confirm auto-fire (FF9 has none: Fast dialog is Memoria's TurboDialog, which follows the game's confirm).

## Settings as a page of its own (0.1.60, as FF8Recomp 0.2.10)
- "Settings ›" opens Settings in the menu window's place: Back, "Settings", one entry per heading() of the page (tocHeadings
  is filled while settingsPage() runs); a tap smooth-scrolls to the heading, markSettingsToc lights the last heading at or
  above the top (the last one at the very end). Unlike FF8, FF9's menu opens pages when the cursor lands on them
  (openSoon), so Settings opens only on A or a tap; the launcher now starts on Mods. Memoria's page counts as part of
  Settings: B / Back from it always return to Settings (before, they did nothing without focus in the page, and Back then
  sent the launcher behind other apps). Tested on the Thor: B, system Back and the Back entry return to the page before
  (Save states), with the d-pad the cursor lands on "‹ Back" and returns to "Settings ›".
- 0.1.61 (as FF8Recomp 0.2.11): the left side is one ScrollView; jumping to a section near the end of the contents
  scrolled it down (requestRectangleOnScreen), and after B the menu came back scrolled with its title cut off. buildPage
  now scrolls sideScroll back to its top whenever the Settings window and the menu swap. Tested on the Thor: "Memoria"
  entry, then B, the menu is at the top.

## Missable warnings (1.0)
- Core/Companion.cs sends "sc": EventState.ScenarioCounter (gEventGlobal bytes 0-1, little-endian; Memoria's
  EventState.cs). FF9_TEST_SC=n tells only the panels the story is at n.
- Missables.java: stretches [from, to) of the counter, each the value the game sets on reaching a place to the one
  for the next. The values are the area anchors of GameJawnsInc/Dream-World-IX's census of every field script's
  counter writes (ff9mapkit/flags.py SCENARIO_MILESTONES; Memoria's own hardcoded ones agree where they overlap:
  Eiko abducted 9860-9990, disc 4 at 11090). The lists are ours, written from the usual missable lists (Stiltzkin's
  bundles, one-time places' chests, the Festival of the Hunt, two ATEs, the Crystal World); no game text.
- Only the stretch the player is in shows, under the place's name, with no reason why it can't be revisited
  (no spoilers). The Auto tab gets a gold strip "Can be missed here: n"; a tap opens the list. A new stretch opens it
  once by itself (prefs miss_seen = its start) with a flash. Settings > Screens > Missable warnings turns it off.
- Not confirmed in play: the exact moment each stretch closes. The anchors are where the game sets the next
  place's value, so a warning can outlast the real point of no return by a scene or end slightly early.

## Speed button steps (1.0, as FF8Recomp 0.2.12)
- Settings > Game > Speed button: On / off (as before: the High Speed booster at the Speed-up booster's factor),
  1.5×, 2×, 3× (then back to 1×), or 1.5× on / off. Passed as FF9_SPEED_STEPS; every Speed press (the panels,
  the touch BOOST row, Select + R2) is CMD_SPEED, so Core/Companion.cs StepSpeed handles them all.
- Memoria's Cheats.SpeedFactor is an IniValue<int>, and FPSManager.AdvanceUpdateCounter counts main loops from
  Time.deltaTime * FastForwardFactor. 2× and 3× set SpeedFactor.Value and turn the booster on; 1.5× turns it off
  and sets Clock.SpeedMul = 1.5, which scales Time.deltaTime (on top of the game's own timeScale, which QuitUI and
  Tetra Master use for pauses) but not Time.time, so play time (SettingsState.UpdateTickTime reads Time.time)
  stays real, as with the booster: Excalibur II's 12 hours aren't shortened. Back at 1× the player's factor
  returns. The booster turned on elsewhere (its menu) sets SpeedMul back to 1.
- The panels read "speedx" ("1.5", "2"...); "speed" (on/off) is on for 1.5× too.

## Mod profiles, ready-made setups, community setups (1.0, as FF7Recomp 2.0)
- ModProfiles.java: Memoria.ini is always the profile in use (the Mods page changes it as before); files/profiles/<name>.xml
  keeps each profile's list (Folder = InstallationPath, which is also the catalog's id; Enabled; Option paths; Options="false"
  = the mod's own). active.txt names the one in use. Every switch first writes the one in use from Memoria.ini (saveActive),
  then applies the other through ModCatalog.writeState (FolderNames/Priorities/ActiveSubMods as before). Mods a profile
  doesn't list go off. profiles/ is outside the game folder: a folder there could be taken for a mod.
- A setup can name mods that aren't installed: their lines wait (Waiting="true") in place. ModDownloader.install asks
  ModProfiles.placeDownloaded before turning a new mod on: the profile in use puts it in its place, on or off, with its
  options; one another profile waits for stays off. The Mods page's profile bar resolves lines whose mod arrived while
  another profile was in use, and offers "Download them" when nothing is queued.
- Setups.java: setups/setups.json (shipped as an asset by build_apk.sh, refreshed from the repository with the catalog).
  Mods by folder; options {"option path": 1|0}. The three shipped setups use mods the Thor has installed (Moguri Mod,
  Moguri 30fps videos, 4K Video Pack) and "The original game" (every mod off).
- Community.java: FF7Recomp's server (one Cloudflare Worker for FF7, FF8 and FF9), game=ff9, mods by InstallationPath
  (checked against MemoriaCatalog.xml there), an X-Install random ID in a header (never in a URL), https only. Share
  sends the catalog mods that are on, in order, with their chosen options.
- Tested on the Thor: Moguri Remastered, Moguri with 4K movies and The original game each made their profile and wrote exactly
  their FolderNames; switching back to Default restored the player's four mods and order; New (all off), Rename, Delete;
  the game started on Moguri Remastered (Memoria.log "Mods: 'MoguriVideo' 'MoguriMain'") and with every mod off; Get mods >
  Community loaded the live server's (empty) list. Not tested: a setup's download taking its place (no download was made),
  sharing (it posts to the server).
- Found while testing: with every mod off, field backgrounds were scrambled. The import wrote TileSize = 64 into the main
  Memoria.ini for an installed Moguri, without the tile_size_64 flag, so nothing put 32 back (All off did the same).
  Settings.tileSize now also puts 32 back when the main says 64, an inactive Moguri backgrounds folder is installed and no
  active mod sets TileSize. Moguri itself still sets 64 in its own Memoria.ini (checked: sharp backgrounds with 32 in the main).
- Also on the Thor: SavedData_ww.dat was the adb shell's, mode 644, from an earlier test restore (Nov 25), so the game's own
  writes to it failed (UnauthorizedAccessException in Memoria.log). Test restores now keep files group-writable (cp over the
  existing file); chmod 660 fixed it.

## On-screen controls (1.0, as FF7Recomp 1.1.71 / its GitHub #99)
- Floating sticks aren't drawn at home: only while a finger holds one (the layout editor still shows them).
- Haptics: on Android 13+ the click plays with VibrationAttributes USAGE_PHYSICAL_EMULATION (touch / unknown usage is dropped
  in Power saving); System checks Settings.System.HAPTIC_FEEDBACK_ENABLED first. Thor: dumpsys vibrator_manager lists
  com.ff9recomp's clicks under PHYSICAL_EMULATION (battery saver itself not switched on for the test).
- Floating areas 50-400%; the snap grid has Extra fine (64 cells), its options in a HorizontalScrollView, single line.

## Touch battle menu (after 1.0, FF7Recomp parity)

- Settings > Screens > "Battle menu" (`battle_ui`, FF7Recomp 2.0.2): Second screen only (default),
  Both screens, Main screen only (the game's own menu and the enemy panel, as before). In battle the second screen (and the
  panels beside the game) show the game's battle menu: enemy tiles (name, HP, weaknesses; a tap opens
  the whole Scan: level, HP/MP, Weak/Halves/Immune/Absorbs, status immunities, steal, drops, EXP and
  Gil; no AP, which FF9 gives per battle), whose turn (portrait, HP, MP, Trance; the others' ATB), and
  the menu the game shows: commands as big coloured buttons (Attack red on top), ability and item
  lists in two columns with MP cost / count, targets (enemies red, party green with portraits; an
  elemental spell's Weak ×2 / Half / Immune / Absorbs per enemy). "Waiting..." while nobody's turn.
- Core/Companion.cs "bm": ButtonGroupState.ActiveGroup (Battle.Command / Ability / Item / Target)
  and ActiveButton give the menu and the game's cursor; BattleHUD's _commandPanel buttons (sibling
  index = BattleCommandMenu, what OnKeyConfirm uses), _abilityScrollList / _itemScrollList dataList
  (index = RecycleListItem.ItemDataIndex), _targetPanel Enemies/Players with _matchBattleId*List
  (battle indexes for GetUnit, not unit ids).
- The game's UI labels read back empty here (UILabel.text); names come from FF9TextTool.CommandName /
  ActionAbilityName and the units.
- A tap: 10000 * group + index through the panels' command ring. The engine sets
  ButtonGroupState.ActiveButton and calls BattleHUD.OnKeyConfirm with that button, so the game's own
  rules, sounds and cursor memory apply; a list row is first scrolled into the list
  (RecycleListPopulator.JumpToIndex, only visible rows exist), then confirmed. Back = OnKeyCancel.
- Trance: a command whose id differs from the member's outside Trance flashes in cycling colours, as
  do the portrait's frame and the Trance bar.
- Thor, battle 336 (default party and `-memoria-party 1,2,3,0`): Item > Hi-Potion > Zidane, Blk Mag
  > Fire > Masked Man and Steal > Masked Man by touch; Back; D-pad up moved the highlight; the
  enemy detail. Not seen yet: Trance, an elemental chip on a weak enemy, the side-by-side layout.
- Second screen only: CompanionView pings the host every frame it draws the touch menu
  (GameActivity.battleMenuShown -> ff9_companion_bm_shown); while the last ping is under 500 ms old
  Core/Companion.cs BattleWindows sets NGUI alpha 0 on BattleHUD's AllMenuPanel, CommandPanel,
  AbilityPanel, ItemPanel, TargetPanel and PartyDetailPanel (each: a panel's alpha didn't reach the
  command window under AllMenuPanel) and on the hand pointer's panel, and puts the alphas back when
  the pings stop or the battle ends. Nothing is deactivated, so the buttons, navigation and the
  game's rules work as before. The battle messages stay. The turn strip shows the others' HP.
- Thor, battle 336: top screen without the command, item and HP windows; Item > Potion > Vivi by
  touch with them hidden; Main screen only showed the game's windows and the enemy panel.
- A tap's OK the game ignores is pressed again (Companion.BattleRetry, as FF7Recomp 2.0.7): 20 frames
  after it, if the member, window (ActiveGroup) and ActiveButton are all unchanged, the tap is redone,
  for up to 4 s, never into another member's turn; a new tap replaces it, and disabled abilities
  (which only buzz) aren't pressed again. FF9 itself closes the command window while paused (the panel
  shows Waiting), so a paused battle takes no taps at all. FF7's other two points don't apply: taps set
  ButtonGroupState.ActiveButton directly (no steering with directions, so back attacks and side options
  like Defend/Change need nothing). Tested on the Thor (battle 336): Attack > Masked Man, Item > Potion >
  Vivi, each pressed once, no retries logged.
- Save states (FF8 0.4.3's stable shim VAs, FF7's hook limit): n/a, FF9's slots are copies of Memoria's
  autosave loaded from the title screen; no memory or host addresses are saved.

## Lossless.dll from Steam's other branches (1.0.3, as FF8Recomp 0.4.6 / its #26)

- Lossless Scaling's beta and its Steam China copy ship a Lossless.dll without the Vulkan shaders
  (RCDATA 353-400): they moved to lsfg-vk.dll (RCDATA 1-98, for lsfg-vk 2's engine). Get Lossless.dll
  from Steam now tries the branches in FrameGen.BRANCHES (public, lsfg-vk, legacy_3.1) and keeps the
  first whose Lossless.dll passes FrameGen.check; depots with config realm=steamchina are skipped.
  FrameGen.check names a picked lsfg-vk.dll (90+ ids in 1-98, none in 101-400) and says what to do
  with a shaderless Lossless.dll.
- FF8's "executor rejected" (closing cdn.Client shuts a shared configuration's web client) doesn't
  apply: SteamLink.Session makes its own SteamConfiguration.
- Thor: Settings > Frame generation > Get Lossless.dll from Steam again: "from Steam's public: added",
  the same file as before (md5 db2e5fd8...). The other branches weren't reached (public still has the shaders).
- Issue 29 (second Blank, Prima Vista Steiner fight): battles 334, 335, 337 and 338 run without mods on
  the Thor have no Pluto armour on Blank and no armour-breaking attack; both come from Alternate
  Fantasy. Answered on the issue.

## Stuck menu hands; Chocograph rows 86 apart (1.0.5, GitHub #68, #69)

- #68: after changing equipment, a menu hand stayed on screen (Equip, then the field). Since 0.1.54
  Object.Destroy switches a list row off at once (#61); Unity keeps it on until the end of the frame and
  calls OnDisable then. Equip's item list keeps the discarded row as the cursor's row, so the game put the
  hand back on it after its OnDisable, and nothing took it off: PointerManager kept the dead row's
  attachList entry, UIPointer.Update (target null) gave the hand back to the pool while it was still
  listed (twice, so the pool held it twice), and one hand was then shown for two buttons or outside
  activePointerList, which RemoveAllPointer doesn't hide.
- Destroyer.DeactivatedEarly: rows switched off by Destroy get ButtonGroupState.OnDisable again when they
  are destroyed (RemovePointerFromGameObject and ButtonGroupList.Remove, both no-ops when done already).
- #69: opened from the world map's choice window (its callback runs in a coroutine, after the frame's
  Starts), the Chocograph list's UITable.Start came at the top of the next frame, after Memoria's
  end-of-frame GOSubPanel.RepositionStaticList, and put the resized rows (61 high, MenuChocographRowCount 7)
  back 86 apart. Player.Frame now runs pending Starts before the end-of-frame coroutines.
- FF9_TRACE_POINTER=1: the hands shown, their targets, and A/K/P (activePointerList, attachList, pool),
  with the attachList entries when it and activePointerList differ. FF9_TRACE_CHOCO=1: the Chocograph
  list's first rows per frame phase.
- Thor, the reporter's save (Salvage Archipelago, on Choco): Chocograph first open 86 apart before, 61
  after. Equip loop by pad (slots, item list, equip, L1/R1, A/B mid-tween): before, three dead-row entries
  and a hand in the pool on screen within 4 rounds; after, 8 rounds with no dead entries (attach at most
  2) and no hand on the world map. Battle 336 ability lists: no exceptions, no dead entries.

## Save states keep the whole autosave; movies (1.0.9, GitHub #76, #75, #73)
- #76: Memoria's autosave has two parts (SharedDataBytesStorage): the game's data, an AES block of
  18432 bytes at 320 + 150 * 1024 in SavedData_ww.dat, and Memoria's extras in
  SavedData_ww_Memoria_Autosave.dat. Slots kept only the extras, so a slot loaded the newest autosave's
  block; Memoria's JsonParser also drops extras whose 95000_Setting/00001_time differs from the block's
  ("Ignoring the Memoria save ... differs from the base save time" in Memoria.log). Slots now keep
  slotN.base too; restore writes it back in place (RandomAccessFile) before the extras. A slot from
  before 1.0.9 (no .base) refuses to load with a message (keep a new one).
- #75: OpenStream made the Y/Cb/Cr textures with no data; Y = U = V = 0 is green in the movie shader,
  shown when the game drew the movie before its first SetTargetDisplayDecodeTime. The first decoded
  frame now goes in at once.
- #73: FieldMap.CenterCameraOnPlayer returns while !MBG.IsFinished(). After a field movie, fldfmv's
  finish callback runs after MovieMaterial set its clock to GetDecodedFrameTime(), and IsFinished needs
  Frame = round(fps * clock) >= TotalFrame = (int)(fps * duration). Our decoded time was the last
  frame's start (FMV006B: 263/15 s, frame 263 of 264), so the camera never followed the player again in
  that field (Vivi after his movie in Alexandria; leaving the area reloads the field). At the end of the
  stream the decoded time is now the end of the last frame, at least the duration.

## CRT filter on the GPU, its styles, RetroArch shader presets (GitHub #74, from FF7Recomp 2.0.16-2.0.18)
- The CRT filter was a Java layer (CrtOverlay, a darkening bitmap) over the game's SurfaceView: it could
  only darken, its lines followed the view and not the picture, and FF7Recomp's styles need the frame's
  colours. It is now a pass of the engine (src/engine/Gfx/Crt.cs); CrtOverlay stays only over the second
  screen's panels (Java views).
- FF9_CRT=style:curvature:vignette (GameActivity, from Settings.crtEnv): style 0 off, 1 Classic, 2 TV,
  3 Sharp monitor, 4 Soft TV (1 + the launcher's crt_style 0-3); curvature and vignette 0/1. Prefs:
  crt_filter (on/off, as before), crt_style, crt_curvature, crt_vignette. Until a switch is touched it
  follows the style as in FF7Recomp (TV and Soft TV curved, Classic with the vignette), so a player who had
  the filter on gets Classic with its vignette: the old look.
- Pipeline.RenderFrame notes the game's picture (PictureRect: the smallest drawn rect of the cameras drawing
  to the screen, or to a screen-sized texture as the world map's, covering at least half the screen each
  way; DrawnRect already has the Stretch modes in it). Device.Present then runs Crt.Apply before frame
  generation takes the frame (FrameGen.Present reads FB 0 of the pbuffer, so generated frames are made from
  filtered ones) and after the WaitForEndOfFrame coroutines (the battle swirl's ReadPixels capture stays
  clean, no lines drawn twice). Only when a frame was drawn since the last pass.
- The pass: FB 0 blitted into a screen-sized RGBA8 GL_LINEAR texture (its own FBO), then one fullscreen
  triangle (gl_VertexID, an empty VAO) with FF7Recomp's CRT_FUNCS/CRT_BLOCK ported to GLSL 300 es,
  precision highp. Uniforms: u_params (style, curvature, vignette), u_rect (the picture in GL pixels),
  u_screen. The 240-line grid is vec2(round(240 w/h), 240) of the picture rect; fetches go through
  picTex() into the screen texture. Outside the rect (bars, the UI on squarer screens) the pixel is passed
  through. Classic is the old overlay's maths (0.76 + 0.24 scan, one column in three at 1.0 and the others
  0.92, 1 - 0.3 r^2 vignette), now on the picture's 240 lines. Styles 2-4: 6 bilinear taps per pixel,
  FF7Recomp measured 60 FPS on the Thor. Afterwards Pipeline.ResetState (the state cache) and the active
  target are restored. Off (FF9_CRT 0 and no preset), Crt.On is false and nothing runs.
- RetroArch presets: librashader 0.12.1's OpenGL runtime (tools/build_librashader.sh: FF7Recomp's
  external/librashader copied into build/librashader-src, cargo --features runtime-opengl, NDK 28.2,
  c++_static, paths under the user's folder remapped to "~" so build_apk's user-name check passes;
  out/librashader/librashader.so, packaged by build_apk.sh). src/host/slang.c (in libff9.so): reads
  $FF9_SLANG/settings.txt (preset= and param lines, written by SlangShaders.write in GameActivity), dlopens
  $FF9_NATIVE/librashader.so, loads the preset at start; on the first frame makes the GL filter chain
  (glsl_version 0: librashader picks 300/310/320 es from the context; no DSA, no cache; GL loader dlsym on
  libGLESv3 then eglGetProcAddress). Each frame: the picture rect of FB 0 blitted into a picture-sized
  texture, the chain draws it into a second one, that is blitted back over the rect; samplers, program,
  VAO, buffers and the fixed state are reset after. Any failure writes $FF9_SLANG/status.txt (off / the
  reason), drops the preset for the run, and Crt.Apply falls back to the built-in style (if the filter is
  on). The launcher's Settings > RetroArch shaders is FF7Recomp's (download of libretro's slang pack into
  files/shaders/slang, a word search over the .slangp list, a slider per #pragma parameter), with prefs
  slang_preset and slang_params:<preset>; TestControl SET takes crt_style, crt_curvature, crt_vignette and
  slang_preset.
- Not yet tested on a device (written without one): the frame rate at 1920x1080 per style, Classic against
  the old overlay, curvature and vignette on each style, frame generation and Stretch on, a squarer screen
  (bars kept plain), the second screen's panels still with CrtOverlay, and librashader's GL runtime on
  GLES 3.2 (a preset's orientation, mipmapped inputs, CRT-Royale's frame rate).

## Player Character Pack battle crash; help bubble after L1/R1; RetroArch presets off (1.0.9, GitHub #77, #72, #74)
- #77: Mesh.GetTriangles/GetIndices/GetTopology added submeshes for an index past the end without
  marking the mesh changed, so Upload returned early and Ibo stayed shorter than SubMeshes; NMesh.Draw
  then indexed past Ibo (IndexOutOfRangeException, the game closed) as a battle with Playable Character
  Pack's Mikoto or Gerome started. Getters no longer grow the list (Unity returns nothing), Upload
  re-syncs when the counts differ, Draw skips a submesh with no index buffer. Thor: -memoria-battle 1
  -memoria-party 22,0 and 23,22 with PCP 1.7.0, 60 FPS, no exception. (Their missing ANH_*_B
  animation names were a red herring: Memoria skips them.)
- #72: UIPanel.UpdateTransformMatrix keeps worldToLocal for the frame (Time.frameCount). Something read
  it (IsVisible) before the menu moved the help panel in the same frame; LateUpdate then rebuilt the
  moved widgets' geometry against the old place (FF9_TEST_HELP probe: Body/Border rtp off by exactly
  the panel's move, -124/-61) and they stayed there, clipped. TransformIcalls now sets a UIPanel's
  mMatrixFrame to -1 when a script moves its transform. Running Update/LateUpdate in script execution
  order (UIPanel is 300) was tried and did not fix it. Thor with the reporter's save and FadeDuration 300.
- #74: RetroArch presets drew a black picture on the Thor (GLES 3.2, librashader 0.12.1 GL runtime,
  status "on", no error; crt-royale and crt-lottes). SlangShaders.ENABLED = false hides the section and
  passes no preset until that is solved. The CRT styles and switches are on (54-58 FPS on the Thor).

## FF7Recomp 2.0.22 parity (1.0.10)
- D-pad on the touch battle menu (Battle menu: second screen only): CompanionView.drawBattleMenu records what
  it drew (Nav: the command and target buttons' rects and tap codes, the one the game's cursor is on; for the
  ability and item lists the columns, count and cursor index). While nav() is fresh (< 500 ms) and the touch menu
  is the one shown, GameActivity.send takes Up/Down/Left/Right (pad, hat, keyboard, touch d-pad) off the game
  and sends 100000 + the entry's tap code; held, they repeat (400 ms, then 130 ms). Commands and targets go by
  where the buttons are (Up/Down: the nearest row that way, then the nearest across; Left/Right: the same row);
  lists by index (± the columns). Core/Companion.cs BattleSelect sets ButtonGroupState.ActiveButton (its sound,
  the hand, OnItemSelect's target highlight) without OK; list rows are scrolled in first (BattlePending with
  bmSelectOnly). A target cursor on a whole side (ct != 0) leaves the directions to the game. Further presses
  within 300 ms go on from the entry sent, before the panels show the cursor there.
- Settings > Game > Quick Launch: the launcher's onCreate presses Play once per process (static quickLaunched)
  when the game is ready, not running, and the files are where they should be. Leaving the game stays in the launcher.
- Settings > Display > Launcher rotation: Landscape (sensorLandscape, as before) or Follow the device
  (FULL_USER, so Android's rotation lock applies). Upright, the layout is vertical: the title, then the menu
  (or Settings' Back and sections) as one row in a HorizontalScrollView, the page under it. A turn rebuilds
  the activity (recreate; the page is kept), after a running job. TestControl SCREEN with an upright size
  (e.g. 540x960@240) shows the portrait layout.
- Mods > Home shortcut...: a profile, then the app's icon or an image (cut square from its middle, 256 px);
  ShortcutManager.requestPinShortcut with an intent extra com.ff9recomp.PROFILE. Opening it switches to that
  profile (not while the game runs) and starts the game; a profile renamed or deleted since says so.
- Moving files to the SD card or an own folder: Storage.writeTest writes 4 MB (seeded random), syncs, reads it back,
  compares and deletes it first; any failure refuses the move with the reason. The last result is in problem
  reports ("Write test:" with the SD card's free space). adb: --ez test_write true on the launcher runs it.
- FF7's catch-up frame skip doesn't apply: FF9Recomp has no frame skipping.
- Upright, the launcher's keys follow the row: Left/Right along the commands (or Settings' Back and sections), Down
  into the page, Up from the page's top back to its command (dispatchKeyEvent; HorizontalScrollView's own arrow
  handling sent the focus back to Play).
- Thor (1.0.10): battle 336, Zidane's turn with the game's windows hidden: Attack > Down Steal > Right Skill > Down
  Defend > Left Item > Up Steal; Item list Potion > Right Hi-Potion > Down Phoenix Down > Left Ether; Ether's targets
  Zidane > Down Marcus > Right Blank > Up Zidane (Cinna at 0 HP isn't a target). Steal's target stayed on Masked
  Man (the party can't be chosen). Quick Launch started the game, and the launcher stayed after STOP; the Default
  profile's shortcut intent started the game, an unknown one said so; the write test passed on the SD card
  (4 MB, about 5 s); SCREEN 540x960@240 showed the upright launcher. Not seen on the device: turning the Thor
  itself upright (it stays landscape), pinning a shortcut to the home screen (Android's own prompt).

## FF7Recomp 2.0.24 / 2.0.25 parity (1.0.12)
- Commands in fixed cells (CompanionView.drawCommands / drawCommandsRowed): by the game's slot
  (BattleCommandMenu: Attack 0, Defend 1, Ability1 2, Ability2 3, Item 4, Change 5), Attack on top, then
  Ability1 | Ability2 and Item | Defend; Change on the bottom row (or after them where there is none). A slot the
  member hasn't got (button inactive, or id None) is a faint outline, not a button and not a D-pad stop. Other
  commands (mods', AccessMenu 7) follow in rows sized for the most seen this battle (reset after 3 s without the
  menu). Thor, battle 336: Blank (Steal, no second ability) kept Item | Defend where Zidane has them.
- Target rows by the action's side (as FF7Recomp 2.0.25): Core/Companion.cs sends "ally" = BattleHUD._defaultTargetAlly
  (the item's or ability's DefaultAlly, where the game's cursor starts). That side gets tall rows (up to 110) and
  36-px names, the other side 52-64 px rows with 26-px names, still pickable. Thor: Attack made Masked Man big and
  the party small; Potion the reverse.

## RetroArch presets on (1.0.13, GitHub #74)
- Every preset drew black on the Thor because librashader samples the copied picture through its own
  sampler objects with a mipmap filter, and slang.c's textures had only their base level: on OpenGL ES
  that texture is incomplete and reads as (0,0,0,1). FF9_TEST_SLANG=1 showed it: input pixels fine,
  output alpha written as 255, colour 0, no GL error. slang.c sets GL_TEXTURE_MAX_LEVEL 0 on both of its
  textures; SlangShaders.ENABLED is true again.
- Thor (Adreno 740, GLES 3.2): crt-lottes 54 FPS, crt-royale 54, crt-guest-advanced 52, lcd-grid-v2 54,
  all upright. Chooser (2,668 presets), parameter sliders and the in-app pack download checked.
- FF9_TEST_SLANG=1 (env.txt) keeps the diagnostics: GL version, the GL debug callback, and input/output
  pixels of the first three frames, in ff9.log.

## Thai and other scripts: font fallback (1.0.14, GitHub #81)
- A Thai translation drew nothing: the game's font (TBUDGoStd-Bold) has no Thai and a dynamic NFont only
  drew from its own file. On the PC Unity's dynamic fonts fall back to Windows' fonts for a character
  they lack. NFont.Pick now looks in the font, then its other [Font] Names (Internal_CreateDynamicFont
  loads all of them; the first draws), then DeviceFonts: files/fonts first, then /system/fonts and
  /product/fonts, regular weights first. FontFile.Covers reads only a file's table directory and cmap,
  so a font is loaded whole only when it has the character; characters no font has are remembered.
  Control characters, surrogates and the private use area are left to the font itself.
  FF9_TEST_NO_FONT_FALLBACK=1 turns it off. Font.HasCharacter counts the fallbacks.
- Launcher: FontList lists fonts with the letters of other scripts too (Thai, Greek, Cyrillic, Arabic,
  Hebrew, Indic, CJK, Hangul...), not only those with 'A' and 'a'; "Add a font file..." under Font copies
  a .ttf/.otf into files/fonts (checked with FontList.usable). Launcher test extra: --es test_page memoria.
- FF9_TEST_TEXT=text (env.txt): the first text field selected gets that text, also as its raw value past
  the field's own validation (the naming screen keeps letters only and drops Thai's vowel and tone marks).
- Thor: FF9_TEST_NAMING=0 + FF9_TEST_TEXT drew "ซีดาน ภาษาไทย ที่นี่" in the game's font with Thai from
  NotoSansThai-Regular, marks above and below in place; with a font added through the picker
  (files/fonts) that one drew the Thai instead. No shaping (GSUB/GPOS): Thai works because its fonts
  place marks by their own outlines; scripts that need shaping (Arabic, Indic) will draw unjoined.

## 2026-12-08: 1.0.15 -- Mods folder (FF7Recomp 2.0.29 parity, its GitHub #120)
- Game files > Storage > Mods folder: the mods in a folder of their own, e.g. the SD card while the
  game stays internal. There: installed/ (the mod folders; game/<folder> otherwise), mods/ (catalog,
  downloads, previews, queue) and profiles/. "Move the mods to the SD card" uses the card's app
  folder (<card>/Android/data/com.ff9recomp/files/Mods: no permission); "Choose a mods folder" any
  folder (All files access); "Move the mods back". Moves run in JobService (Pause/Continue, copy
  first, old copy deleted only after the whole copy, write test and free-space check first).
  Storage.modsRoot/modFolders, GameInstall.mods and ModCatalog.modFolders replace game/ for mod
  folders; Memoria.ini stays in game/. A whole-storage move leaves a mods folder inside it alone.
- The game: Memoria names a mod by its folder relative to the game folder (FolderNames +
  "/" + path), and Android's shared storage has no symlinks. The host gives Mono a PINVOKE_OVERRIDE
  (src/host/modsdir.c): System.Native's path calls (Open, Stat, LStat, Access, OpenDir, MkDir,
  Unlink, Rename, RmDir, UTimensat, ChMod, ReadLink, RealPath, LChflags) map a path whose first part
  after the game folder is a folder in FF9_MODS_DIR to there. Mono's own assembly loads
  (Compat.LoadFile, HarmonyCompat.LoadFrom: a mod's scripts) and theora.c's movie opens map through
  ff9_mods_path too. FF9_MODS_DIR is only set when a mods folder is in use; otherwise the override
  hands nothing out.
- Settings.tileSize looks for Moguri in the mods folder and the game folder (a Moguri left in the
  game folder with Moguri off kept TileSize 64: scrambled fields).
- HP at impact (FF7 2.0.29's other half) needs nothing here: Memoria applies damage in
  SBattleCalculator.CalcMain, called from the effect's hit (btl_cmd.ExecVfxCommand via the SFX
  thread), and the number comes up from that same result, so FF9's bars and the panels' HP
  (BattleUnit.CurrentHp) already drop with the number.
- Thor: a test mod (Moguri's title_bg.png tinted red) in the SD card's Mods/installed, storage_mods
  set: the Mods page listed it ("added by hand"), the host logged "mods folder: ..., 1 mod
  folder(s)", the title came up red, fields drew right. "Move the mods back" moved it into game/
  and cleared the setting; "Move the mods to the SD card" with the real 15.7 GB of mods stopped
  with "not enough free space: ... 1.2 GB free there" and moved nothing. Without a mods folder,
  Moguri HD as before.

## 2026-12-08: 1.0.16 -- touch controls and hotkeys (GitHub #82)
- Hotkeys set while the game kept running did nothing: the game's process (":game") read the launcher's
  settings once, and Play only brings the running game back (singleTask). GameActivity.readControls
  now runs in onCreate and again in onResume with MODE_MULTI_PROCESS (re-reads the file the launcher's
  process wrote): hotkeys, Settings > Buttons, the pad's hotkeys and Speed only. Swap confirm and
  cancel stays as the game started (Memoria reads SwapConfirmCancel from Memoria.ini at start).
- Hotkeys on the touch pad: TouchControls.setHotkeys maps each on-screen button to its Android key
  code (L1/R1/L2/R2/L3/R3/X/Y/SELECT/START); a button whose code is a hotkey's does the hotkey
  (GameActivity.hotkeyAction, shared with the controller's) and the game doesn't get it; it shows the
  hotkey's short name under its own. Settings > Hotkeys' dialog lists those buttons to pick without a
  controller; picking L3/R3 turns on the pad's extras (touch_extra).
- Android's Back (nav bar button or gesture: a KEYCODE_BACK not from a gamepad/joystick source) is the
  game's cancel, as the pad's B (XInput A; XInput B with Swap confirm and cancel). A controller's own
  Back/View stays Select.
- A and B's OK / Back labels follow Swap confirm and cancel.
- Settings > Game > Speed only (no cheats), "speed_only": the second screen's deck is Menu, Save,
  Load, Speed; Extras shows only High speed; the pad's BOOST is a SPEED button (one tap = High speed,
  lit while on). The deck and Extras change at the next game start (CompanionView reads it once).
- The game's controller config (Config > Controls > Custom, ConfigUI group "Config.Controller") only
  leaves on Pause, i.e. Start ("Press [Start] to exit": the icon is the 360's Start, not Select);
  the pad's START does it on the Thor. Nothing changed there.
- Thor: touch L3 with hk_speed=THUMBL set while the game ran, back through Home + launcher: logcat
  "hotkey hk_speed (KEYCODE_BUTTON_THUMBL)", Speed toggled once (Memoria's own L3BindCheat didn't
  also fire); `input keyevent KEYCODE_BUTTON_THUMBL` the same; KEYCODE_BACK closed the main menu
  and the controller config; labels B "OK" / A "Back" with the swap; deck and Extras with Speed only.

## 2026-12-08: 1.0.17 -- the touch pad's A and B the right way round (GitHub #82, second report)
- FF9 PC (and Memoria with SwapConfirmCancel=0) confirms with XInput A (0x1000) and cancels with
  XInput B (0x2000); the game's own Config > Controls > Custom lists A "Conf/Talk/Look", B
  "Cancel/Dash". Checked on the Thor: pad 0x1000 in the main menu opened Item, 0x2000 backed out.
  The touch pad's A was CIRCLE (0x2000) and B CROSS (0x1000) since the start, so its "OK" cancelled
  and "Back" confirmed; 1.0.16's Android Back sent XInput A, i.e. confirm. Now A = 0x1000, B = 0x2000,
  Back = B (A with Swap confirm and cancel). The 1.0.16 note that "KEYCODE_BACK closed the main
  menu" was wrong for swap off.
- The controller config screen: Start leaves the button list for the Keyboard / Controller row (the
  list's hand goes away, little else changes); Cancel then leaves the screen. With the reversed pad,
  "Back" confirmed straight back into the list, so it looked as if Start did nothing.
- Settings > Buttons > "Also on the on-screen buttons" ("button_map_touch"): ButtonMap.apply on the
  touch pad's buttons and triggers too (GameActivity.send). Hotkeys on touch buttons are still taken
  before it.
- Not done: on the Thor, a SET of button_map / button_map_touch from adb while the game ran, then
  launcher + Play (GameActivity onResume ran), did not reach the game (the tap still went through the
  old map); a fresh start did. 1.0.16's re-read on resume (MODE_MULTI_PROCESS) may not see changes, or
  the game's process may write its stale copy back (CompanionView's miss_seen / deck_tab apply()).

## 2026-12-08: 1.0.18 -- the game's command grid; Always the full view (FF7Recomp 2.0.30 parity)
- The touch battle menu's commands now sit where the game's command window has them: Companion.cs
  sends each command button's localPosition (x, y), and CompanionView.gameGrid makes columns from
  the distinct x and rows from the distinct y (top first). FF9's window (Thor, battle 336):
  Attack -158,79 | Defend 157,79; Ability1 -158,0 | Ability2 157,0; Item -158,-79 | Change 157,-79.
  1.0.12's fixed cells (Attack big on top, Item | Defend, Change on the bottom row) didn't match
  how the D-pad moves in the game; the bottom row is now Back | More (Change has its own cell). A
  place a member has no command for keeps its faint outline; mods' extra buttons land where the
  game puts them. Thor: the grid drawn as above; Right, Down, Left, Down went Attack > Defend >
  Wht Mag > Summon > Item.
- Settings > Screens > Always the full view (battle_full): each battle opens as More shows it
  (header, tabs, enemy tiles, party, deck) on the Auto tab; Close still shrinks it for that
  battle. Set when a battle starts (a test battle starts already in battle). Thor: on, battle 336
  opened full with the same grid.

## The panels' Load goes through the title; the panels' window skin at full alpha (1.0.19, GitHub #83)
- The panels' Load (GameActivity.loadLatestFromPanel -> CMD_LOAD) called Serializer.Autoload over the
  running field or world map. The game only ever loads from the title, so the old scene's state stayed:
  player control off (panels dimmed), the menu blocked (the panels' Menu did nothing), the moogle's hand
  pointer tied to the old scene, and an EventEngine.ProcessEvents NullReferenceException right after.
  TestLoad.LoadFromPanel now runs Memoria's soft reset (UIKeyTrigger's steps through reflection, each
  skipped if this Memoria lacks it: this one has no DialogManager.CloseAll and FadeEventSetColor takes a
  Color32), goes to the title and loads the autosave 120 frames after the title is up (as FF9_AUTOLOAD).
  On the title itself it loads at once. Thor: world map -> Load -> title -> field, panels lit, no
  exception, the panels' Menu opens the menu with its hand.
- CompanionView.window drew the skin's BitmapShader with `fill`, whose alpha is whatever the last draw
  left (the dim's, a highlight's): the header and windows came out black or grey from frame to frame.
  It sets fill opaque first.

## 2026-12-08: 1.0.20 -- the battle lists in the game's own column count (FF7Recomp 2.0.32 parity)
- FF7 drew its Limit list two to a row while the game's window is one column. FF9's touch ability
  and item lists were 1 column on narrow screens and 2 on wide ones, whatever the game showed.
- Companion.cs now counts the distinct x places of the active RecycleListItem rows in the game's
  list (the current button's parent) and sends it as `bm.cols`; drawBmList and the D-pad nav use
  it (1 narrow / 2 wide only before it is known). Read on the Thor: the ability window (Wht Mag)
  and the item window are both 1 column in this game, so wide screens now draw 1 to a row too.
- Thor: the second screen's Item list and the game's window (Battle menu: both screens) kept the
  same entry under Down, Right, Down (Potion > Hi-Potion > Hi-Potion > Ether).

## 1.0.21: mobile saves' controller map, Save at this moment, slots picked on the panels (GitHub #84)
- Saves from the Play Store / iOS versions keep their platform's controller map in
  Settings.cfg.control_data_joystick (Android: "LeftTrigger Android", "RightTrigger Android",
  Pause "JoystickButton10", Select "Empty"). With Controller: custom, HonoInputManager.SetPrimaryKeys
  takes it as it is, so Start (JoystickButton10, past joyButtons' 0-9) did nothing. Core/ControllerMapFix.cs
  (the reporter's patch, ferryh4l-png) translates such a map slot by slot to the PC names, keeping the
  player's swaps, and calls SetPrimaryKeys when the controls are custom. Translate checked on the PC
  against the Android (Japanese layout), iOS, PC and swapped maps.
- Save at this moment: Save (panels, hotkey, Select+R1) sends CMD 7; Core/Companion.cs SaveNow runs
  Settings.UpdateTickTime + Serializer.Autosave (as EventEngine) when the player walks freely (field or
  world map, FieldHUD/WorldHUD, IsPlayerControlEnable, EventEngine.GetUserControl, no movie, not one of
  EventEngine's noSave moments), and reports "asv"/"asvr" (1 saved, 2 failed, 3 not now). GameActivity
  waits up to 4 s, then copies the autosave as before. Memoria's DisableAutoSave never calls back: 3 s timeout.
- The deck's Save and Load open a slot window (CompanionView.drawSlotPick): ten slots with place and
  time; Save writes the slot tapped, Load loads it (GameActivity.loadFromPanel). Hotkeys keep the
  automatic slot.

## The yellow world map (GitHub #85): the game's evening light, not a bug
- Memoria's WorldConfiguration.GetWeatherLight: within 22016 units of Treno (329728, -240896) the world map
  uses WeatherColors.csv's Evening rows (everything golden yellow), within 15104 the Night ones; also the
  south of the Forgotten Continent (evening) and Memoria's entrance (purple). Seen on the Thor: Burmecia and
  the desert at Cleyra are weather 0 (daylight), next to Treno weather 1, closer weather 2.
- FF9_TEST_WORLD=x,z/x,z/...[:frames[:scenario]] (files/env.txt, with test_load 1:2) puts the player at each
  place and logs the weather. A scenario also moves the launcher's miss_seen: put it back afterwards.

## Effects played again ring over themselves (1.0.22, GitHub #86)
- Gizamaluke's Grotto's bell (event scripts of 702-704) is sound 1314 (se070003, 1.53 s) played seven times,
  0.2 s apart, volume 125 down to 26. Memoria made a voice per play until February 2026; its leak fix (#1354,
  #1388) has SoundPlayer.StaticCreateSound keep the profile's voice while it exists, so each strike restarted
  the one voice (our #48 restart; SaXAudio on the PC does the same) and only the faintest rang out.
- Compat.CreateSound replaces StaticCreateSound: a one-shot SoundProfileType.SoundEffect still ringing gets a
  new voice, unless it started within 2 frames (#53). Loops, music, voices and battle effects (Sfx) keep one.
  SoloudStart fades the oldest of the same sound at 8 voices (Memoria: 2, which cut the first, loudest ring).
- FF9_TEST_SOUNDS=id:frames:vol,vol,... (files/env.txt, with test_load 1:1) plays an effect as a field script
  does; FF9_TEST_NO_EFFECT_VOICES=1 is the old way. Thor, 1314:12:125,95,75,55,45,35,26: one voice sought
  back six times before, seven voices each played to 1.5 s after. Blk Mag still opens with one select sound.
- The Lindblum hideout's looping sounds (1595, 1610) are hums, not bells: the reporter's bell there not found.

## A stopped voice is never started again (1.0.23, GitHub #86)
- The bell #86 was about is also a stream: field 702's script (7:17; 703 and 704 alike) plays "song" 27 with
  FF9SOUND_STREAM_PLAY every second while the hand bell is answered. The Tantalus hideout (565, 5:13) does
  it with stream 6. STREAM_PLAY stops the stream first (a 0.1 s fade to a scheduled stop), then
  StaticCreateSound finds that voice still there and starts it over: it ended 0.1 s later, and every other
  strike was silent. 1.0.22 gave new voices only to SoundEffect profiles; these are Song.
- Compat.CreateSound makes a new voice, for any type, when the old one has a stop scheduled
  (ff9_voice_stopping in soloud_ext.cpp).
- FF9_TEST_SCRIPT=object:function[:frames] runs a field script's function: with FF9_TEST_FIELDS=702:1500,
  7:17 is the great bell, 6:14 the answering bells. FF9_TEST_SOUNDS=6:60:127,127,127,127:stream plays a
  stream again and again (565's object 5 isn't there late in the story). FF9_TEST_REUSE_STOPPING=1 is the old way.
- Thor: before, strikes ended at 0.1 s every other time; after, each rings until the next, both streams.

## RetroAchievements, Casual mode (1.0.24, as FF7Recomp 2.0.33)
- RetroAchievementsLink.java: sign-in (login2; the token in app-private storage, never the password), RA's set
  11247 and the player's unlocks before each Play (patch, startsession), unlocks sent with h=0 always. Every
  request says FF9Recomp/<version> (Android N) rcheevos/<version>. Files in files/achievements: ra-all.txt (the
  set), ra-set.txt (what runs here), ra-unlocks.txt, ra-pending.txt. src/host/ra.c evaluates it with rcheevos.
- The set reads PS1 RAM. Core/RetroAchievements.cs fills a virtual PS1 RAM, and MIRRORS says what is filled in:
  an achievement reading anything else doesn't run. 89 of 104 run. How the addresses were identified:
  - 0x7AEF0 event variables (gEventGlobal, 2048 bytes): chocographs are bytes 187-189 on both; then each flag the
    set names is set by the PC script of the very field it names (164, 303, 1104, 1807, 1903, 2204, 2513, ...).
  - 0x8B28C + 0x90*n player records (equipment +0x39, AP +0x58, magic stones +0x17/+0x1F): the party pointers the
    set compares are 0x90 apart, and "all abilities" wants an AP sum of 17614, the sum of the PC's ability tables.
  - 0x8B9C4 key items, two bits each (26 King of Jump Rope, 27 Athlete Queen, 67 and 68 fit the scripts' ids).
  - 0x8B25A a number per place, 0x8B25C field, 0x8B25E battle scene; 0x8B79C party; 0x8B7B0 gil; 0x8B7BE btl_result.
  - 0x109264 + 0xD0*n the enemies' HP, MP, ATB (the party's four before them); 0x109B30 a value per battle, matched
    to the PC's scenes by the boss's HP. Gizamaluke, Zorn and Thorn, and Kraken start at 65535 on both.
  - 0x8980C the disc, one bit each (here from the story's counter); 0xBD990 field, battle, world map or ending;
    0x7F87A the music's tempo (BPM * 65536 / 300); 0x76F74 the countdown and 0x8B02C the play time in 1/60 s.
- FF9_TEST_RA_DIR=<folder> (files/env.txt): a ra-set.txt of its own, unlocks written there and never sent; the
  values are logged as they change.
- FF9_TEST_RA_POKE=field:address:bit,... with FF9_TEST_FIELDS and FF9_TEST_SC sets an event flag in its field, as
  the chest or talk there does. Thor, in a test folder: 23 boss fights (FF9_TEST_IMMORTAL=2, all four discs) and 8 of 9
  flags unlocked the right achievement (3100 also wants its key item gone); none unlocked on the wrong disc or from
  a load. All the per-frame ticks together take 0.4 ms. The sending was not tried with a real unlock: it is FF7Recomp's code.

## RetroAchievements: the other 15 (1.0.25): all 104 run
- These read a minigame's, a talk's or a battle command's own memory. Core/RetroAchievements.cs writes there what
  the PC game has for the same thing; what the PlayStation showed over several frames goes out one step a frame:
  - A Grumpy Mule?: field 52's map variable 25 counts the refusals; its special scene comes at 61, the set's count.
  - You Pervert!: 107's object 1, talked to (text 297) while its variable 0 is 1 (he stands and stares).
  - Snappy Eyes: 1858's map variable 47 (wins in a row; 50 gil doubled nine times is 25600).
  - Defossilization: flag 3255 in 1421. Moving Statue: flag 3599 in 2204 ends a won and a lost try alike; a lost
    one shows text 272. Culinary Master: the Gastro Fork (84) got in 656-659 with 99 frogs.
  - That Familiar Tune...: 3053's song 82 gives way to 148. Moguo: the world script's object whose code has
    "variable 24 >= 16"; 17 talks.
  - Tetra Master: QuadMistGame.matchResult.perfect, read at the table from QuadMistDatabase's own copy (saved
    later). Hecto Master: 100 kinds with the Card menu open. Blackjack: the EndGame scene after Ending.
  - Battles: 0x10996C / 0x109970 point at who acts and on whom (records 0xD0 apart from 0x108EFC), 0x109279 is the
    first enemy's status (bit 0: KO), 0x1FFDCE the number shown. The booster's 9999 doesn't count.
    Ragtime Mouse's last visit is known when the battle starts (bytes 195 and 196 both 0xFF).
- An object's own variables start at buffer[vofs * 4]; its ebData is only its own piece of the script.
- FF9_TEST_RA=name (Core/RaTest.cs) brings each about. Thor: all 15 unlocked; a lost pie, a Waltz beaten by the
  party and a card game won but not perfect did not. Set the saves back first: entering a field autosaves.
- A field's script variables (EventEngine.GetMapVar is just _context.mapvar) are there only once StartEvents has
  run for that field (1.0.59). Before it, while the scene already says FieldMap, _context is null on the first field
  after a start (ff9.log: "TODO ra: TargetInvocationException ... NullReferenceException at EventEngine.GetMapVar",
  that frame skipped) and the last field's or battle's on any other (StartEvents clears mapvar later). The tick read
  the last field's numbers for a few frames: Baku's count started from them, so refusals could go uncounted; the
  sword fight's and the rope's counts showed another field's. RetroAchievements.EventsStarted: each field and battle
  loads a new EventEngineUtils.EntryTable, which StartEvents takes as sObjTable; the variables are read when that
  table came while fldMapNo named this field, sObjTable is it, gMode is 1 (field) and _context is set. With
  FF9_TEST_RA_DIR the log says "ra: field N events not yet up / up". Thor: Continue into 52, mule unlocked;
  FF9_TEST_FIELDS=52,53,64,52:300:6 three rounds, each change not yet up then up, nothing thrown.

## RetroAchievements: unlocks are never lost on the way (1.0.26, as FF7Recomp 2.0.39)
- sync() drops an unlock only when RA has it or refuses that achievement itself. 429, 5xx and 401 keep it. A refused
  sign-in (RA: HTTP 401, code invalid_credentials) leaves retroachievements.txt.expired: nothing more is asked until
  the player signs in again, and the Achievements page and Play say so.
- Another account signing in: the first one's waiting unlocks go to ra-waiting-NAME.txt and come back with it (they
  were deleted). retroachievements.txt.last says whose they are, also after a sign-out.
- A refused startsession no longer empties ra-unlocks.txt. Tested on a PC against a local server playing each case.

## The picture changes shape while the game runs (1.0.27, GitHub #87)
- Core/ScreenShape.cs. Screen.width/height used to stay what they were at the start, while the camera followed the
  window: after turning the phone or hiding the side panel, characters slid off the field's background. Now Screen
  follows the window and what Memoria works out once from it is worked out again (field widths, the menus' width,
  Dialog's limits, the loaded field's offset, scroll, background and walkmesh).
- Static readonly fields that have to change lose InitOnly before anything using them is compiled (Unlock). Ask for
  FieldInfo.FieldType first: Mono fills in MonoClassField.type lazily, and it is null before that.
- MapWidths: Memoria holds a field's width against 220 lines to lay it out and against 224 to call it narrow. Between
  the two the two halves disagreed: the first room (map 50, 480 wide) on a 19.5:9 screen had its light 82 to the
  left of Zidane, also when started in that shape. Only screens wider than 2:1 are touched; 16:9 keeps Memoria's list.
- Tested on the Thor with wm size 2340x1080 set while the game ran and before it started (both must look the same),
  back to 16:9, and by hiding the side panel: maps 50, 100, 101, save 1:1, menu, world map, battle 336.
  FF9_TEST_FIELDS=50:1800 with test_load 1:1 gets to the candle room.

## Vibration strength, moved buttons beside the panels, touch sounds (1.0.27, GitHub #88, #89)
- Haptics: motors without a click effect of their own get a 25 to 70 ms pulse (EFFECT_CLICK falls back to about 10 ms
  there). The Thor has the effects, so the pulses themselves were not felt on a device.
- TouchControls.offsetScale: moves shrink by the buttons' own factor beside the panels, so the layout keeps its shape.
- LauncherActivity.clickSound: an accessibility delegate sounds each click, by touch or controller, once.

## Save files on the launcher's Saves page (1.0.28, GitHub #90, as FF7Recomp's Save files)
- The page was "Save states" and showed only the Select+R1 slots, so a player with in-game saves saw ten empty slots.
- SaveFiles.java reads SavedData_??.dat (Memoria's SharedDataBytesStorage): header 320, 150 previews of 1024, the
  autosave's block, 150 blocks of 18432; Memoria's pages 2-10 are the same file in ExtraSave_1..9. Every part is
  AES-256-CBC with one key and IV (PBKDF2-SHA1, 1000 rounds; the password is SecureString.ToString(), so the type's
  name), so moving a save copies ciphertext: preview, block and SavedData_ww_Memoria_SLOT_SAVE.dat (0-based).
- Deleting writes the game's own "NONE" preview and block; the saves go to files/save-trash for Undo (one delete deep).
- The header's latest slot and save (the Load screen's cursor, the Cloud menu) follow a moved save, or go to the
  newest one left.
- No Android classes in SaveFiles: checked on the PC that moving, swapping or undoing gives back identical bytes and
  that an emptied place equals one the game left empty. On the Thor: a moved save loads (test_load 2:0), the game's
  Load screen agrees, and nothing changes while the game runs. test_load writes miss_seen: put it back after.
- #91 (renderer option): the engine has one renderer, OpenGL ES 3, which is what FF7Recomp's option switches to.

## Frozen at the logo after a resize (1.0.29, GitHub #93)
- 1.0.27's ScreenShape asked for PersistenSingleton<UIManager>.Instance when the window changed shape. In the first
  seconds (scenes 0 and 1) there is none yet: Instance makes an empty one, the Bundle scene's real one removes itself, and
  every frame throws in UIManager.get_IsPause. Now it waits (UiUp) until the real one is there. Reproduced on the Thor
  with `wm size 1080x1440` as soon as ff9.log says "scene 0"; the resize has to land before "scene 1".

## The flame on Garnet's hood (1.0.29, GitHub #78)
- Map 67 (EVT_ALEX1_TS_STAGE_2C): effects 129 and 128 hang on object 3, the burning hood; its script plays the hood flying
  off (animation 1049) and deletes the object, never the effects. AnimStop puts the hood back in its idle pose for the one
  frame before, so the effects stayed beside Garnet. Core/FieldEffects.cs: an effect whose object is destroyed goes out.
  In all field scripts only four others delete an object with an effect on it, and they switch it off themselves.
- FF9_TRACE_SPS=1 logs the effects. Field scripts: p0data7.bin is uncompressed, the .eb files can be cut out by name.

## CPU time per frame (1.0.29, GitHub #91)
- A Helio G99 phone had 16-20 FPS in the first room at any resolution: the time went to the CPU. Thor, map 50 without
  Moguri, FF9_TRACE_PROFILE=120: 28.6 ms a frame, now under 16.7 (60 FPS, waiting for the display); map 67 20.4 -> 13.6
  before the tiles were joined. (Below 16.7 ms the Thor lowers its clock, so the parts' times stop falling.)
- Field background tiles that follow each other with one material are one draw (Pipeline.DrawTiles): 780 draws -> 78 in
  map 50, 489 -> 12 in save 1:1. FF9_TEST_NOBATCH=1 is the old way. Compared on 12 maps, with 1009, 1015 and 2850 (#63).
- Skinning is C (src/host/skin.c), and a pose the buffer already holds is not sent again. Shader constants, render state,
  variants and programs are looked up once (ConstInfo, GlState, NMaterial.Variants); constants are sent when they differ.
- SendToCamera looked for OnPreCull etc. by reflection per camera and frame. The update loops walk only the behaviours
  that have the method (9,000 of the game's have none). FF9_TRACE_DRAWLOG=frame is FF9_DRAWLOG for env.txt.

## OnGUI for mods (1.0.30, GitHub #92)
- IfaMods 2.3's multiplayer overlay (Memoria.Coop.CoopOverlay) draws with Unity's IMGUI, which did nothing here. GUI,
  GUILayout, TextEditor are C# in the game's UnityEngine.dll; Gfx/Imgui.cs (events, clip, ids, windows, the loop),
  Gfx/ImguiDraw.cs (styles, text, default skin) and Icalls/ImguiIcalls.cs are the player below them.
- Each frame: Layout before every event, the touches, Repaint, to each behaviour with an OnGUI, except Memoria's own debug
  views (Gui.Own, by class name): those never ran here and stay off. Nothing runs without such a mod.
- Control ids have to be the same from event to event: State.Ids, found by hint from the last one on (as Unity).
- Style states are normal, hover, active, focused, onNormal... (GetStyleStatePtr's index), not the order of the properties.
- Touches on the game's picture had never reached the engine (GameActivity.touchGame -> ff9_touch_put/take). They go to
  OnGUI only, not to UnityEngine.Input, so the game's own menus don't change. No hover without a finger.
- A GUI.TextField opens the naming screen's keyboard box, also with a controller (\u0002 before the text); OK types it as
  key events with Enter at the end.
- FF9_TEST_IMGUI=1 shows a page with one of each control (tested on the Thor by `input tap`). Not tested with IfaMods.
  Missing: bold, italic and size in rich text, keys from a hardware keyboard, GUIStyles and GUISkins saved in assets.

## Mods' overlays on a phone (1.0.31, GitHub #92)
- IfaMods' overlay works, but its icons were small and lay under R1 / R2 and the D-pad. Two answers, both tested on the Thor
  with FF9_TEST_IMGUI=1 (not with IfaMods, which we don't have):
- Settings > Display > Mod overlay size -> FF9_GUI_SCALE -> Gui.Zoom: while an OnGUI runs, Screen.width / height and the cameras'
  screen points (WorldToScreenPoint, pixelRect) are that much smaller and the projection makes it larger. Letters are made at
  their size on the screen. A mod that scales itself by Screen.height cancels it out, and one that keeps a screen point from its
  Update has it in full pixels. 100% (as before) is the default.
- MODS under SELECT (TouchControls): there only while a mod's OnGUI runs (ff9_gui_shown -> nativeGuiShown, polled). It puts the
  rest of the pad away and back. With it on the pad, a touch on an on-screen button no longer reaches the overlay too (keeps()).
  It doesn't count in its group's bounds, so saved layouts stay where they are.

## Cinna, Marcus and Blank in the battle scripts (1.0.32, GitHub #29)
- Steiner's fight below the stage (battle 337, EVT_BATTLE_TH_E003) ends with him breaking Blank's Pluto armour; here it hit
  Zidane or Cinna, who turned into a second Blank. Not Alternate Fantasy, as 1.0.3's notes had it: it happens without mods.
- Cause, in Memoria (2026-11-09, still in its repository on 2026-12-06): EventEngineUtils.GetEventCharacterSId finds no script entry
  for those three in the game's own battle scripts, so EventEngine.StartEvents makes no object for them, and what the script asks
  about them is answered with another member's values. Core/BattleActors.cs gives them Quina's, Eiko's and Amarant's entries, as the
  original game and ff9play.CharacterIDToEventId do, and characters added by mods any free one. Battles only.
- FF9_TRACE_BATTLE=1 logs the units and the enemy scripts' variables (the target is at bytes 3-4: 0 before, 4 = Blank now).
  Event scripts (.eb) can be cut out of p0data7.bin by name; a TextAsset's length is the 4 bytes before "EV".

## Destroyed objects are gone before the frame is drawn (1.0.32, GitHub #78)
- Destroyer.Flush ran after the render; in Unity what Object.Destroy removes goes after the updates, before rendering. Garnet's thrown
  hood was back in its first pose for that one frame. FF9_TEST_DESTROY_LATE=1 is the old way (compared by screen recording).

## CPU time in battles and on the results screen (1.0.32, GitHub #91)
- Thor, battle 1 without mods, FF9_TRACE_PROFILE=120, logic per frame: choosing commands 10.2 -> 6.1-6.6 ms, results screen 8.1 -> 3.8 ms.
- GameObject.Find("Battle Camera"), up to 7 times a frame, walked all 27,000 objects each time: the cache of answers was emptied by
  anything switched on or off. Core/Objects.cs NameIndex keeps the objects by name. FF9_TEST_FIND_CHECK=1 compares with the walk.
- Phase (Objects.cs): a bit per behaviour that is on; 7,000 were asked each frame for the 30 to 170 that run. FF9_TEST_PHASE_CHECK=1
  compares them all. Both checks were clean in battles, menus, the world map and 8 fields.

## FF7Recomp features (1.0.32, GitHub #94)
- Lock rotation, Picture-in-picture (GameActivity), Sharpen (Crt.cs, FF9_SHARPEN; don't test the copy's alpha, it is 0), Battle+ revives
  (Core/BattlePlus.cs, FF9_BPLUS_REVIVE, off by default). The last one standing is caught at once, before the party counts as lost.
- The panels' portraits, icons and world map are the game's own, saved to files/worldmap once and for good, so mods turned on later never
  showed: PanelPictures clears them when the mods that are on change (worldmap/mods.txt). Tested with a made-up portrait mod.

## Text boxes in the bars and the CRT filter (1.0.33, GitHub #95)
- On a field narrower than the screen the filter stopped at the picture's edge, so the part of a text box over the black bar was
  plain and brighter. Crt.cs's lines, curve and sharpening now go on past the picture (u_rect is still the picture); only what is
  off the screen is black. The vignette of styles 2-4 is the screen's, as the picture's goes to black at its edge. RetroArch presets
  get the bars at the sides too, at the picture's height.
- FF9_TEST_STORY=n puts the story at n before each FF9_TEST_FIELDS change. The reported scene: test_load 1:1,
  FF9_TEST_FIELDS=1663:900, FF9_TEST_STORY=6950, A for the next line. Tested with Classic, TV (curved, vignette) and a made-up preset.

## Moved on-screen buttons held upright (1.0.34, GitHub #96)
- TouchControls.offsetScale: the layout editor is landscape only, so a group's or button's move is a fraction of the screen held
  sideways. In Portrait the pad under the picture is about as tall as wide, and moves were taken from its own width: a button moved
  across came out halfway (the reporter's L1 put under L2 stood 0.8 of a button to the right, R1 the same the other way). Moves are
  now fractions of the sideways screen at the buttons' size (shorter side), which is what 1.0.27 did beside the panels; the whole
  screen held sideways is as before.
- Thor: the reporter's layout in landscape looked the same as on 1.0.33 (pixel-identical). The Thor can't be held upright for the
  game (its settings overlay keeps landscape), so the portrait case was checked with a script of place()'s sums, old against new.

## Card game result text (1.0.35, GitHub #98)
- Tetra Master's WIN/LOSE/DRAW/PERFECT (QuadMistGame.ResultText, a SpriteRenderer) was set, on and opaque but never seen. Its shader
  Custom/QuadMistResult (and ...Shadow, Blend One One / RevSub) is a lit surface shader: texture x 8 x (_LightColor0 + unity_SHA*
  ambient). The QuadMist scene (level15) has no light and a flat ambient of 0.2; the engine gave the SH terms 0, so the text added black.
  Pipeline.Builtin now gives unity_SHAr/g/b = (0,0,0,0.2) to Custom/QuadMistResult* and Custom/EndGameResult* (the blackjack game's,
  x 2, level10: same ambient) only. Other shaders that read unity_SH* (world map VertexLit, Memoria's battle Toon/Realism, NewShader)
  keep 0: changing those wants side-by-side checks with the PC. Sprite meshes now carry a (0,0,-1) normal as Unity's do (the shader
  normalizes it; zero gave NaN).
- FF9_TEST_QUADMIST_END=player:enemy (with FF9_TEST_QUADMIST): the match ends at the player's first turn with that score and the result
  text is logged. Thor: LOSE (4:6) and WIN (6:4) drawn with their shadows. The blackjack result was not run (it needs the ending).

## Memoria battle Realism/Toon ambient (1.0.37, GitHub #101)
- PSX/BattleMap_StatusEffect_RealLighting (and _Toon) take all their ambient from unity_SHA* (RealLighting also SHB*/SHC). On the PC,
  HonoluluBattleMain.UpdateAmbientLight renders a ReflectionProbe of the battle scene, makes it the skybox (PSX/Skybox_Cubemap:
  cube x _Tint 0.5 x 4.5947938 x _Exposure), ambientMode Skybox, intensity 1.5 (Toon 0.8, _Exposure 0.5) and DynamicGI.UpdateEnvironment.
  The engine gave 0, so the characters had only the shader's fixed direct light (dark, Thor-confirmed in battle 336).
- Now DynamicGI.UpdateEnvironment (with that skybox) asks Pipeline to measure the screen's mean colour after the cameras, every 6th
  frame until the battle has faded in (lum > 0.03 and steady), max ~6 s; L0 = mean x that scale (Realism 3.446, Toon 0.919), L1/L2 0,
  given only to PSX/BattleMap_StatusEffect_* shaders; cleared at every non-additive scene load. FF9_TRACE_ENV=1 logs the samples.
  Thor, battle 336 (Prima Vista): ambient 0.83/0.61/0.51; characters look like Realism-off brightness plus directional shading.
  Before the measurement (the fade-in) the old 0 remains. Not compared with a PC capture.

## Narrow field cameras on 19.5:9 (1.0.38, GitHub #103)
- PSXCameraAspect narrows NarrowMapList.RestrictedCams only while ActualPsxScreenWidth < 401; RestrictedWidthScenesList forces
  maps 50/70/501/507 to 320 only above 478. 2340x1080 (and 1754x810) is 476: Baku's entrance (map 50 cam 1, bg 320) was drawn
  full width, and CenterCameraOnPlayer's clamp for a bg narrower than the field (threshmargin = w - PsxFieldWidth = -165,
  threshright 0) let the camera follow the characters over [-165, 0]: the bg slid from side to side (Baku on the stairs).
- Widescreen.NarrowCams (after the LateUpdates, FieldMap scene, ActualPsxScreenWidth >= 401): sets the main camera's rect as
  PSXCameraAspect does under 401 and holds camera.localPosition.x at round((bg w - PsxFieldWidth) / 2), the bg filling the
  narrowed picture as on the PlayStation. Logs "widescreen: field N camera C narrowed to W of F".
- Thor, wm size 1080x2340, New Game to Baku: before, the bg's right edge went to 1555 px of 2340 mid-descent; after, 398-1940 in
  every frame, Baku on the stairs. 16:9 untouched (returns under 401). The other RestrictedCams fields not visited.
- 1.0.39: the characters were still off on the narrowed camera. Their shaders (PSX/FieldMapActor, _Toon, _RealLighting, Actor_Abr_*,
  shadow) add the field offset in clip space as _OffsetX * _MulX with _MulX = 1 / HalfFieldWidth (242 at 485): with the camera's rect
  narrowed to 320, its ortho projection spreads 320 pixels over the picture, so the offset was 320/485 of what it should be. Baku was
  drawn ~23 px right of the stairs' middle at the top step (Thor, 1080x2340, resolution 1). NarrowCams now sets _MulX to
  2 / (PsxFieldWidth * cut) each frame it narrows (OnWidescreenSupportChanged puts Memoria's back at each field tick, before it runs).
  FF9_TEST_NO_NARROW_MULX in env.txt turns it off for comparison. After: Baku centred on the top step and down the middle.
- #103 point 4 (battle shows a void at the left): not a shift. PsxProj2UnityProj is symmetric (-HalfScreenWidth..+HalfScreenWidth);
  at 476 PSX wide the Prima Vista battle room's model ends inside the picture on the left (16:9 would crop 39 px a side). Same on
  Memoria PC at that aspect. Left as is; a 16:9 battle crop would be an option, not a fix.

## 4:3 battle effects, battle ambient, Leave (1.0.42, GitHub #104/#105/#106)
- #106: without widescreen, PSXCameraAspect narrows the Battle Camera's rect to the 4:3 picture. Pipeline.RenderCamera draws a
  camera with image effects into a temporary texture the size of its part, with ViewportRect (0,0,1,1); during that render
  WorldToScreenPoint lost the part's x, and SFXDataMesh particles (the casting aura) subtract SFX.screenWidthOffset: drawn a
  bar's width left of the caster. NCamera.ScriptRect keeps the on-screen rect for scripts while it draws there, and
  GL.Viewport (SFX.ResetViewPort, screen pixels) is moved by RenderTargets.PartOrigin into that texture.
  Thor, battle 336 -memoria-party 1, Fire: aura 240 px left of Vivi on 1.0.41, on Vivi on 1.0.42 (4:3 and 16:9).
- #104: the battle ambient (1.0.37) is measured on the Battle Camera's own picture, read right after it draws: no 4:3 bars, no
  menus, and no fade (the fade-in is drawn over it later), and taken after three samples within 3%. The whole-screen sample
  took the first dim frames of the fade (ambient 0.09) and counted the bars. Thor, battle 336: 0.93/0.71/0.59 at 4:3,
  0.94/0.73/0.61 at 16:9, taken at frame 18. Scale (Realism 3.446) unchanged; not compared with a PC capture.
- #105: GameActivity.leaveGame started a new LauncherActivity on top of the one under the game, so each played game added one
  and Quit (finishAndRemoveTask from a non-root activity) closed only the top one. Now CLEAR_TOP|SINGLE_TOP returns to the
  same launcher (onNewIntent); its after-game Steam upload waits for the game's process to end (afterGame, while resumed).

## D3D9 rsq/nrm of zero (1.0.43, GitHub #104)
- Memoria's NormalSolver.SmoothCharacterMesh (custom shaders on) runs Mesh.RecalculateNormals then its own angle-threshold
  RecalculateNormals(mesh, 120). A vertex used by both faces of a thin two-sided part (a lizard's fin, Freya's ears) sums
  opposite face normals: zero. PSX/BattleMap_StatusEffect_RealLighting normalizes it in both stages (rsq + mul, nrm). On D3D9
  hardware 0 x inf = 0, so the part keeps base x (wrap diffuse + ambient); GLSL gave inf x 0 / normalize(0) = NaN: solid black.
- D3D9ToGlsl: rsq -> d3dRsq (largest float for 0), nrm -> d3dNrm (zero for a zero vector, also for NaN). Every translated shader.
- Not changed: the ambient is still one colour (L0) measured from the battle camera's picture, so it follows the camera angle
  (more sky = brighter); the PC renders a 128 cube probe at (632, 500, -1560), all layers, and gets L1/L2 (top/bottom light)
  too. A real probe render (6 faces, SH projection into unity_SHA/B/C) would be the next step.

## Battle Realism/Toon ambient from a reflection probe (1.0.44, GitHub #104)
- ReflectionProbe.RenderProbe now asks Pipeline for the probe; at the start of the next frame Pipeline.RenderProbe draws the six
  faces (128 x 128, 90 degrees, near 0.3 / far 1000 as Unity's probe defaults, all layers, cleared to black) from the probe's
  GameObject (Memoria: EnvironmentCapture at 632, 500, -1560) through RenderCameraOnce with a camera of its own, reads them
  back and projects them into L2 spherical harmonics (texel solid angles, cosine lobe 1, 2/3, 1/4, divided by pi as Unity's
  ambient), packed as unity_SHAr/g/b, SHBr/g/b and SHC. ReflectionProbe.texture is Textures.Black ("UnityBlack") until then,
  so UpdateAmbientLight waits a frame as on the PC. DynamicGI.UpdateEnvironment multiplies them by the skybox scale.
- Now the same light whatever the battle camera sees (#104: the lizard brighter than the dragon on the same field). On Prima
  Vista (battle 336) only the floor is within 1000 of the probe: L0 0.085/0.053/0.045 (x 3.446 = 0.29/0.18/0.16, was
  0.94/0.73/0.61 from the screen) and light from below (L1 y -0.11), so darker, more contrasted characters. Toon: 0.078.
- FF9_TEST_ENV_SCREEN=1: the 1.0.37 to 1.0.43 screen measurement (L0 only) instead, for A/B. FF9_TRACE_ENV=1 also writes
  files/probe_0..5.png (+X, -X, +Y, -Y, +Z, -Z). The screen measurement stays as the fallback when no probe was drawn.
- Not compared with a PC capture; the PC's colour space (the 4.5947938 skybox factor) is kept as in 1.0.37.

## The freeze at a battle's start (1.0.46, GitHub #91)
- Two parts. Around the swirl: _Swirl calls UnloadUnusedAssets in the frame it asks for SwirlScene, with the old scene still loaded
  (nothing to free), and ChangeScene again as the swirl ends. Each was up to five full collections: 42 + 99 ms on the Thor, 423 + 423 ms
  in the reporter's log (Helio G99). The first is skipped now (Unloader.Asked), and the second is one collection: what a material or
  sprite holds hangs on its managed object in a ConditionalWeakTable while the GC runs, so its textures are found in the same pass. ~30 ms.
- After the swirl: HonoluluBattleMain.Start, one frame of 1.3-1.6 s on the Thor (new session), 1.2 s of it decoding ~190 animation
  clips through TreeFields (a dictionary of boxed floats per key). Keys are plain floats in the mapped bundle: KeySpan reads them there.
  Now ~0.5 s for a session's first battle, 0.13 s for the next one. What is left of the first is materials (shaders), textures, the game's code.
- Bundles.Find keeps the answer for names that aren't full paths (it went through every name of the bundle each time).
- FF9_TRACE_HITCH=ms logs every frame that took longer, with its parts, scripts, engine calls and asset classes read.
  FF9_TEST_CLIP_CHECK=1 decodes every clip the old way too and compares (Thor: 250 clips, 185,338 keys, none differ).
  FF9_TEST_UNLOAD_ROUNDS=3 is the old repeated unload: FF9_TEST_FIELDS over 10 maps with the swirl leaves the same textures either way.
- Seen on the way, older than this and not fixed: each field change leaves about two field models' 512x512 render textures
  ("98_0 (Instance)_RT"), ~2 MB, something still reaches them. Also left: SFX_Rush.CreateScreen's ReadPixels, ~45 ms before the swirl.

## Sounds: the crash after unloaded effects, 64 voices (1.0.47, GitHub #108)
- #108: with the Playstation Sounds mod the music goes silent for a moment in LV5 Death. Both logs of the report have
  SoundLib.Update throwing KeyNotFoundException: SdLibAPIWithSoloud.SoundCtrl_Stop's log line looks up the sound's
  data, which SoundEffectPlayer unloads (all of it, every 20 effects) while voices still use it. It stops each ended
  voice in Update, so it threw every frame until a new voice was made, and the players after it were not updated.
  Compat.SoloudStop does the same steps without the lookup. FF9_TEST_OLD_STOP=1 is the old way.
- SoLoud mixes 16 voices at once and leaves out the quietest: past 16 the music went silent and came back when
  voices ended. The limit is 64 now (FF9_TEST_VOICE_LIMIT).
- Thor, test_load 1:1, FF9_TEST_MANY_SOUNDS=600:45:3 (45 different effects, 3 frames apart), FF9_TRACE_MIX=1: before,
  1000+ exceptions and "music LEFT OUT"; after, none of either with 38 voices.
- NOT reproduced: the mod itself (not downloaded here). LV5 Death (effect 154, FF9_TEST_EFFECT=154 makes every enemy
  attack play it) has 5 voices with the game's own sounds, so neither cause is proven for that spell.

## Temporary files; the cache that grew at every start (1.0.47, GitHub #109)
- AssetBundle.CreateFromMemory wrote game/cache/bundle<len>_<GetHashCode>.bin: an array's hash code is another one at
  each start, so 3.7 MB stayed behind each time (834 files, 2.6 GB on the Thor). Now mem<len>_<SHA-256>.bin, kept and
  reused; the old ones are deleted at the first bundle of a start.
- Game files > Storage > Temporary files: size, Clear, when the game closes (off), after an app update (on):
  game/cache, the app's cache dir, mods/previews. No size limit as in FF7/FF8Recomp: mods are installed unpacked here,
  there is no mod cache to grow. A gold dot beside Game files when an app update is out.

## Battle camera (1.0.47, GitHub #109)
- Core/BattleCamera.cs: right stick turns, L2 + right stick up/down zooms, R3 resets (Settings > Game > Battle camera).
  It is applied in NCamera.View only. Scripts reading worldToCameraMatrix get the game's own: Memoria's smoothing
  (SmoothFrameUpdater_Battle) puts back what it read on a later frame, and the turn added itself up to a black picture.
- Battle effects are drawn at screen places worked out for the plugin's camera: while an action with an effect is
  under way (runningActions[].sfxList) the turn eases away, and outside PHASE_NORMAL.
- Tests: FF9_TRACE_BATTLECAM=1; PAD takes --ei rx / ry (-32767..32767) and lt (0..255). -memoria-battle takes the party
  of the save in place: with the shared test save (level 99) battle 1 is over before anything can be pressed.

## Battle camera stays during regular attacks (1.0.48, GitHub #109)
- Only effects other than Memoria's "short" ones (SFXData.IsShortSpecialEffect: the weapon attacks) ease the turn away.
  During an action without any (or with only those) the plugin's matrix is held under the turn (BattleCamera.held), so an
  enemy attack's PlayCamera doesn't cut; let go 0.5 s after the last one.
- A short effect is an SFXDataMesh.Raw: its frames are recorded at LoadSFX, in PSX screen places (z = -depth) for the
  camera of that moment. BattleCamera.Flash (from Pipeline.DrawMeshNow, found by the vertex array itself) takes each
  mesh's middle back to the world and to the turned camera, and sizes it by the depths. The plugin draws a flash 200-550
  nearer than its target, so it is turned at the target's depth.
- The vertices are changed, not the matrix: SFX_*.txt multiply x and y by the vertex's own z.
- Thor: battle 336 and 1 with -memoria-party 0,3,2,1, FF9_TEST_IMMORTAL=1, the turn at 54, 76 and 119 degrees; Fire
  (-memoria-party 1: DOWN, A, A, A) still brings the game's view back. FF9_TEST_EFFECT did not change the Ogre's attacks.

## Hidden finds on the area map (1.0.49, GitHub #111)
- What has no model was missing from the Map tab. AreaMap.Code now reads it from the field's script (so mods' scripts count too).
  All 204 hidden finds are one macro, a code entry looping over the player's distance to a place: "set G6[220] = x, G6[222] = z,
  G5[226] = G1[taken bit], G6[224] = item". 74 more have the item 29999: nothing there, only a line of text.
- Chests, people and regions that give something set their own bit, G1[7168..7807] of gEventGlobal, to 1: taken finds go, opened chests
  are an outline. FICON (0x68) is the bubble: 0 is ?, 1 is !. Regions with one and no exit, and loops with a place, are small dots;
  those within 350 units are one (the Cargo Room's table has four regions).
- Thor: New Game, the Potion at the back of map 50 (the dot goes when it is taken), and maps 302, 801, 1863, 3053. FF9_TEST_MAP=1 logs it all.
- Tents and inns (GitHub #110): in the game's scripts a moogle's tent gives half of the maximum HP and MP, an inn everything (SETHP 9999).
  FF9_TEST_HURT=1 with FF9_TEST_SCRIPT=7:12:200, FF9_TEST_FIELDS=1860:1500 (Alexandria's inn): 1 HP -> full for all twelve.

## Scripts run in their execution order; the sky on black after a battle; Colour saturation (1.0.50, GitHub #112, #113)
- Each MonoScript has an execution order (UIPanel 300, HonoBehaviorSystem 600, the tweens -95 to -91, 30-odd others).
  Only Awake and Start followed it; Update and LateUpdate ran in creation order. UIPanel.LateUpdate built the menus'
  meshes before HonoluluBattleMain.LateUpdate placed the battle numbers, so a new one was drawn where its pooled label
  was last (or mid-screen) for a frame. Player.BuildPhases sorts now; AssetDB.Order has AddComponent's types.
  FF9_TEST_NO_ORDER=1 is the old way. Menus, equip, status and field compared step by step: the same.
- Back on the world map after a battle, part of the sky dome showed on the black for as long as the map had taken to
  load: Core/LoopDelay.cs has why. To see it: FF9_TEST_LOOP_DELAY=1, the camera turned north-west before the battle.
- FF9_TEST_SCENE_SHOTS=n, FF9_TEST_MSG_SHOTS=n, FF9_TEST_FLASHES=1 (Core/SceneShots.cs): pictures of single frames.
- Colour saturation: Crt.cs (FF9_SATURATION, percent), the last step of the pass, after the CRT styles; a pass of its
  own after a RetroArch preset (that combination not tested).

## The DS view (1.0.51)
- Settings > Screens > Second screen look (`second_style`, 0 Panels, 1 DS view): DsView.java draws, CompanionView feeds it, takes its
  touches (Hit, H_DS for its own pages) and sends the D-pad through it (Nav). Only where the view is at least as wide as tall and
  not Side by side; else the panels. Drawn on 1240 x 1080 units, scaled to fit.
- FF9_DS_VIEW=1 (set by GameActivity) makes Core/Companion.cs save more of the game's art (DsArt) and send `row` (0 back), `gearI`,
  `by` (which gear teaches it), `stealI` and `ui` (UIManager.State: with the game's menu open the party leaves the second screen).
- The areas' chart (DsView.paint, on its own thread, once per area): the world map picture's blank paper and burnt edge, the floor as
  land. A name the game cuts short ("By the Stee") is completed from the place's or the neighbours' names.
- The world map picture now comes from a mod's own file when there is one (ModPicture: Moguri's painting); the asset loaded by its
  resource name is the original.
- A command that Trance changes is known from the member's command set too (TranceOnly), for a battle that opens in Trance.
- Missables.brief: each thing in a few words, for the line under the place's name; keep it beside the long texts (English, Spanish).
- Without the game: FF9_TEST_FEED=1 (files/env.txt) records files/feed (state.json, map-<field>.json, the UI atlases); then
  `am start -n com.ff9recomp/.LauncherActivity --ez test_panels true` draws the panels on files/feed/state.json and map.json, also on
  an x86 emulator with arm64 translation, where the game itself crashes at its start.

## Abilities stay on when a mod changes their cost (1.0.52, GitHub #114)

- PLAYER.ValidateSupportAbility (each load) compares max - cur stones with the sum of the costs there are now, and clears all of a
  character's support abilities when they differ. A mod with its own AbilityGems.csv (Alternate Fantasy) makes them differ; the PC
  has it too. Core/AbilityCosts.cs replaces it: counts again, keeps them, takes the last ones off only while they don't fit.
- FF9_TEST_NO_ABILITY_COSTS=1 (files/env.txt) is the game's own check. Log: "ability costs: Zidane: ... 11 of 11 abilities kept".
- To test without downloading a mod: a folder in game/ with only StreamingAssets/Data/Characters/Abilities/AbilityGems.csv (other
  costs) in FolderNames. Alternate Fantasy itself was not on the Thor.
- Abilities a character can't learn under the mod, or that don't exist there, are still left out by Memoria (JsonParser).
- The Thor's shell grep has no \| : use grep -E.
- On one screen (1.0.53; FF7Recomp #145): `ds_view_below`, off by default, the DS view under the game in the portrait layout (and Side by
  side held upright), centred in its room; without it that area keeps the panels whatever `second_style` says (1.0.51 went by its shape).
  The Thor as a phone: `wm size 2340x1080`, `wm fixed-to-user-rotation enabled`, `wm user-rotation lock 1`; back: `wm user-rotation free`,
  `wm fixed-to-user-rotation default`, `wm size reset`.

## Abilities that no active mod defines (1.0.54, GitHub #115)

- The Kupo Heroes Pack has a second set of options, "Compatibility for Alternate Fantasy". Chosen with Alternate Fantasy off, Zidane's
  list (Abilities/Zidane.csv) names SA 10002 and AA 20005, which nothing defines. AbilityUI.InitialData and CheckAAType look them up
  without asking first: KeyNotFoundException, and the Ability menu stays empty. The PC would do the same.
- Core/AbilityLists.cs, as a field, world map or battle loads: such entries become the empty entry (ID 0, AP 0), in place, since PLAYER.pa
  goes by position. The commands' ability lists too. Log: "ability lists: Zidane has abilities that no active mod defines, left out: ...".
  FF9_TEST_NO_ABILITY_LISTS=1 (files/env.txt) is the game's own behaviour.
- The launcher says it under the options' title when the mod it names is in the catalog and not on (ModCatalog.neededOff).
- To test without the mod: a folder in game/ with the game's Zidane.csv plus the lines SA:10002;10 and AA:20005;10, in FolderNames.

- 1.0.58 (built as the parked 1.0.55): a save has the AP by ability ID (JsonParser pa_extended) and loading finds the place by ID, so 1.0.54 lost the AP of left-out
  abilities at the first save: gone when Alternate Fantasy was turned on again. The entries get their IDs back while the game writes or
  reads a save: JsonParser's two overrides (called through ISharedDataParser) are short calls to its public methods, done by
  AbilityLists.Save/Load. Which abilities are equipped is the game's own check on loading: it takes off the ones that don't exist.

## D-pad styles (1.0.58, as FF7Recomp's #147)

- touch_dpad: 0 ring, 1 cross, 2 four buttons (Settings > Controls, and Size and layout); only the drawing differs.

## The guide page (1.0.54, GitHub #116)

- GuidePage.java: the page and its two buttons. The last page is in the preferences file "guide" (the game's process writes it; the
  launcher's own file belongs to the launcher's process), with the address it was set for: another address starts over.
- Alone, also on the emulator: `am start -n com.ff9recomp/.LauncherActivity --es test_guide https://...`.
- 1.0.55: the DS view is the second screen's default (`second_style` 1; the user, 2026-12-19, as FF7Recomp 2.0.51). One screen keeps the
  panels unless `ds_view_below`. A device where the setting was ever saved keeps its choice.

## The launcher redesigned (1.0.56; the user's request for FF7, FF8 and FF9, as FF8Recomp 0.4.28)

- Brief, audit and the prototype: docs/launcher-redesign.md. Seven entries: Play (`home`), Mods, Saves, Settings, Controls,
  Game, Help (`report`). What were entries are tabs (TABS, L1 / R1): Mods (mods, catalog, downloads), Saves (states,
  savefiles, cloud), Controls (controls = Shortcuts, buttons, onscreen), Game (game, achievements). Quit is on Help.
  menuOf(page) is the entry a page belongs to (a mod's page: modBack's; memoria: settings).
- The window at the top is the HELP line: helpOf (WeakHashMap) gives a row its note; a global focus listener shows it,
  else the launcher's state (statusText, which updateStatus writes).
- Settings: SETTING_GROUPS, seven groups of rows built from Settings.OPTIONS (optionRow: A opens the choices, Left /
  Right step, a switch flips; setOption does what the old radio buttons did besides). "@" rows are built in
  addSpecialRow: CRT filter (crt_filter + crt_style as one choice, Curvature and Vignette under it), On one screen
  (portrait / side / side_left as one choice: side wins over portrait, as GameActivity reads them), Language, RetroArch
  shader and Frame generation (their old sections as a page of the group: subPage), Memoria, the guide address,
  Updates, Storage (storageSection, out of the old Game files page). Search runs over every group's and the Controls
  tabs' rows: name, note and choices.
- Controls > Shortcuts: Select + R2 / R1 / L1 / held Start, each with a button of its own if wanted (GameActivity.HOTKEYS,
  setHotkey); the picker lists what each button does now (usesOf) and asks before taking one in use. Open the panels
  (panel_key) moved here from Controls. Memoria's L3 / R3 and the battle camera are listed; the Select combos stay fixed.
- Pitfalls: firstFocusable() skipped the rows (a LinearLayout that takes the focus itself), so a group opened with the
  cursor left on the menu; and rebuilding a page dropped the focus onto Play, whose focus listener then opened Play
  (`building` guards the menu's listeners while a page is built). Settings' search box would take the first focus and
  open the keyboard: focusContent skips it.
- Tested on the emulator (ff9-emu, no game): every page and tab, a group by controller (A, Left / Right, B), the choices
  window, search, the Shortcuts picker taking R3 with its warning, Play's rows by touch. The Thor was not connected.

## Levels on the area map (1.0.57; FF7Recomp 2.0.62's)
- Core/AreaMap.cs: the walkmesh's triangles joined by `neighborNdx` (walking from one to the other) are one piece; a piece of
  fewer than 6 triangles (a step, a platform for a scene) goes with the nearest larger one. Each piece is a level with its heights
  (y up: the game's y negated, as the player's `pos[1]`). More than one: the geometry gets `"lv"` (each shape's level, -1 none:
  a region's dot) and `"levels"` ([low,high]), the live map `"lv"` (the player's level: the piece under the player nearest in height).
- An exit (a region, no height) has the level under its middle when only one piece is there, else -1. FF9 has no ladders on the
  walkmesh (its ladders are scripts), so no kind 12.
- The views group levels whose heights overlap (150 to spare): the player's group as always, the others faint under it; an exit on
  another level is faint with a ▲ or ▼ (DS view: a yellow arrowhead). Seen in 43 fields: 6 with two groups, e.g. Dali/Field (450,
  the upper path) and A. Castle/Neptune (1752, the statue's platform). The DS view paints its chart again when the player's group changes.
- The DS view's party strip: one or two members each in the middle of their half (they leaned left).

## The DS view's "Don't miss:" lines (1.0.58; the user's report)

- DsView.heading cut each warning at the guide's book (x 925) with "…" ("chests on board, on the ro…"). missLines():
  a little smaller (34 down to 30) when that keeps each warning on one line, else the words go on to the next line from
  the left (under "Don't miss:"), the second warning on a line of its own; three lines at most. The chart starts 42
  lower for a third line (paint's `miss` is the line count now, in the plan's key).

## Close the app after the game (1.0.58, GitHub #118) and the desktop (GitHub #117)

- Tested on the Thor: Quick Launch on, close_after_game on, the app opened from the home screen; the leave dialog
  says "Leave: the app closes."; Leave → "game left: closing the app (close_after_game)", the task gone. TestControl
  SET takes it as a boolean (--ez). Test pad: Select+Start is buttons 0x30 held 1.5 s.
- #117 can't be tried without DeX; on the Thor (no desktop) the panels still go to the second screen, and display.txt
  has the new "input:" line (the Odin Controller as a gamepad; desktop no).

## PNG images decoded in the host (1.0.60, GitHub #120: loading times)
- The first world map of a session froze the Thor for ~3 s with Moguri: WMRenderTextureBank.Awake loads its 65 loose PNGs
  (29 megapixels, one of 4096x4096), and Png.Read undid the filters byte by byte in managed code, through three buffers.
  src/host/png.c (zlib, NEON for the Up and Paeth filters) decodes 8-bit RGBA/RGB without interlacing into the texture's
  buffer; every other kind, and damaged files, still go to Png.Read. Any mod's PNGs gain, not only the world map's.
- Thor, test_load 1:2, warm files: that frame 2430 ms before (FF9_TEST_SLOW_PNG=1), 1140 ms after; image.decode 1860 -> 568 ms;
  heap after it 668 -> 444 MB. FF9_TEST_PNG_CHECK=1 decodes each image both ways: 81 images, none differ. A fuzz test
  (1500 made-up PNGs, 27,000 damaged ones, buffers ending at an unreadable page) found nothing.
- FF9_TRACE_HITCH counts image.decode now. Other loads measured then (Moguri, video packs): field changes 0.24-0.5 s, the first
  one ~0.8 s; a session's first battle 0.9-1.4 s before
  this, in HonoluluBattleMain.Start (-memoria-battle 336: 21 images up to it, 885 -> 234 ms, none differ; the frame itself not timed after). Left on the world map: ~1050 meshes read in one frame (0.45 s).

## Updates for mods the app didn't install (1.0.61, GitHub #122)
- An update was only offered for a mod with files/mods/<folder>.version, which only the app's own downloads write. A mod from
  the imported game or copied in by hand never got one, and nothing said so. installedVersion now falls back to the mod's own
  ModDescription.xml, as Memoria's launcher does. Neither there: the list says "version not known" and its Info page has
  "Download <version>" (asks first; the folder is replaced). Mods > Check for updates fetches the catalog now (else once a day).
- An update leaves a mod that is off, off (it was turned on).
- Tested on ff9-emu (no game): made-up older KupoTweaks (Update) and PSXButtons (off, Update all), PSXPortraits without a
  description (Download): all three replaced, versions kept, FolderNames unchanged for the two that were off.
- 1.0.62 (FF7Recomp 2.0.64/2.0.65 parity): the DS view's commands in the middle of their cells, the hand just before the
  chosen word (it was half a hand to the right). Checked and not needed in FF9: a press from the second screen held after
  its goal changed (FF9's battle taps call the game's own confirm and select, no held buttons; a new tap ends a retry); unlearnt
  abilities in the lists (FF9's own windows show them as blank rows, so the second screen keeps the same rows for the D-pad).

## Where the story goes on (1.0.63; FF7Recomp 2.0.65's, kind 13)

- AreaMap.Story: in each object's script, the places that set the ScenarioCounter (global UInt16 0: `05 DC 00 … <LET op> 7F`,
  or Int16 0xD8) inside at least one `if` that tests it. An if is an expression (0x05, reverse Polish, 0x7F) followed by opcode 2
  (jumps when false) or 3 (jumps when true) and a short counted from after itself. Tokens: variables 0xC0 | type << 2 | source
  (0x20: two-byte index; EBin.VariableSource Global 0, Map 1; VariableType SBit 0, Bit 1, Int24 2, UInt24 3, SByte 4, Byte 5,
  Int16 6, UInt16 7), 0x7D short, 0x7E int, 0x78 an object's field (2 bytes), 0x79 / 0x7A a system value (1 byte), 0xD3 Memoria's
  own; the rest EBin.op_binary (B_LT 24 … B_OROR 40, B_LET 44 …). `ildump type <dll> EBin/op_binary` now prints the values.
- Only what the player sets off: a region's walk-in or [OK] function (entry type 1, function tags 2 and 3) or a character's talk
  function (type 2, tag 3). An object's ebData is its entry: type (0 code, 1 region, 2 object), function count, then (tag, offset
  from byte 2) pairs. Tags: 0 init, 1 loop, 2 walk-in, 3 talk / [OK], 10 and up functions others call.
- Left out: places whose tests read a key (B_KEYON 79, B_KEYOFF … B_KEY2 88-92): 41 of them put the story back while a button is
  held, debug left-overs; and a place that sets the counter to where it is or lower. In the game's 818 field scripts (dumped with
  FF9_TEST_DUMP_EB=1, US) 17 places are left, e.g. Evil Forest/Trail (252, 2260 → 2270 toward the Spring), Dali's inn, Cleyra's
  cathedral, Burmecia, Fossil Roo, Pandemonium. The field's own code (531 guarded sets in all) and characters' loops move the story
  as scenes the field plays by itself: not marked.
- Waits(): the tests around one such place, on gEventGlobal and the field's mapvar; one the evaluator can't read (an object's
  field) counts as passing, but one test of the counter has to be read and pass. Regions (cid 3) at their middle, actors
  (cid 4) where they stand. Things() runs every second, so the marker goes once the counter moves.
- Thor: FF9_TEST_FIELDS=252:90, FF9_TEST_FIELDS_ONCE=1 (new: one change, then stay), FF9_TEST_STORY=2260: the marker over
  the way to the Spring on the DS view and the panels' Map tab; at 2270 it is gone.
- Drawn as FF7's: a yellow bobbing triangle in the panels, an inked one on the DS view's chart (on another level: faint).
- FF9_TEST_MAP=1 logs "area map story uid … places N waits …" with each test's bytes and value.

## Places on the world map (1.0.64; FF7Recomp 2.0.66/2.0.67's)
- Core/Companion.cs Places: the game's own full map's points (WMUIData.NavigationLocaition[ActiveMapNo, i], i < 64; the index is
  Memoria.WorldPlace less 1), whether it shows each (WMUIData.LocationAvailable: found) and their names (FF9TextTool.GetTableText(0)[i + 1],
  63 → 49 as WorldHUD.DisplayLocationName). Sent as "wpl": [WorldPlace, x, y (fractions of the map picture, y down), found, name].
- Fitted on the Thor with the game's full map open (Select on the world map; FF9_TEST_NAVI=1 logs it): a dot stands at
  4.82 vx + 373, 4.82 vy + 57 on a 1920 x 1080 screen, the 1273-wide picture centred (44 of 46 found dots within 5 pixels). The party,
  chocobo and airship (WMUIData's fractions of the map's room) were drawn as fractions of the picture and so stood ~3 % right of where
  the game's own map has them: OnPicture now gives what the game draws (room = widget less (96, 80), offset (-18, 14), 360.4 right of the
  screen's left). The Mist Continent's map (ActiveMapNo 0) by the same code, not seen.
- WorldPlaces.java: towns, places and hidden spots (chocobo spots, marsh huts) by WorldPlace; names only for found ones (close up: all
  found; whole world: towns), placed round their mark, towns first, never over another name or mark or the party. Not found: a faint mark.
- Where the story goes next: every field script's constant writes of the ScenarioCounter (FF9_TEST_DUMP_EB, 889 of them), kept where the
  field's area is a place on the map (ALEX → Alexandria, EFOREST → Evil Forest, ICE, DALI, LIND, GIZ, BURMECIA, TRENO, CLEYRA, PINA,
  FOSSIL, MOGNET, PATA, MAGE, SARI, SUNA → Desert Palace, OEIL, EST, DAG, IPSEN, LAST → Memoria); for a counter below the next such
  write, its place. Drawn yellow over it, or an arrow at the edge when off the close-up. Thor: FF9_TEST_SC=4700 → Cleyra, 2600 → Dali.

## Reading ahead; the Guide button; Quit (1.0.65, GitHub #120, #123, #121)
- #120, 5-6 s of black before a battle, was the SD card, not power saving (Thor: 1.4 s with it on). The bundles hold their objects in
  hash order: a battle reads ~16 MB in ~300 places of files of up to 535 MB. Through the mapping each place waited for the last one and
  brought 128 KB along: 193 clips took 2.8 s from the Thor's card; the same ranges by madvise(WILLNEED) first 0.58 s, by 8 threads 0.65 s.
- Assets/ReadAhead.cs, src/host/readahead.c: each bundle object's own pages are asked for before it is read; an asset's preload table as
  the game asks for the asset; and what the last battle and world map read (cache/read-BattleMap.txt, read-WorldMap.txt, written when
  the scene is left) at the first map of a session, at SwirlScene, and as the world map loads. The world map's blocks (game objects,
  transforms, renderers, filters, meshes) are left to the kernel's own read-ahead: one request each took 2 s longer.
- Measured with p0data2/3/4/5 on the Thor's card, the card unmounted and mounted again before each run (nothing cached), the black screen
  from a recording (ffmpeg blackdetect): 5.6 s before; 2.7 s for the first battle ever; 1.5-1.6 s once there is a list, as from
  internal storage. World map's two long frames 6.1 -> 2.6 s. Not measured: Moguri's own bundles and field changes from a card.
- FF9_TEST_BUNDLES=dir reads the base game's bundles that are in dir from there; FF9_TEST_NO_READ_AHEAD=1 is the old way;
  FF9_TRACE_HITCH also logs what was read ahead.
- #123: guide_button (Settings > Second screen) off takes the book off the panels, the battle strip and the DS view. Leave (DS view's
  More page; the panels' Extras tab) asks as Select + Start does. Quit is back in the launcher's menu, off the Help page.
- #121 (half-speed battles, Retroid Pocket Duo): not reproduced. Thor, Original / Smooth 60 / Smooth 120, the last at 118 Hz: 15.0 battle
  ticks a second in each. Every battle now logs its 4th to 14th second ("battle speed: ..."), so a report shows it.
  FF9_TRACE_BATTLE_SPEED=1 logs every 2 s, with the ATB gauges.

## Android 10 (1.0.66, GitHub #124)
- minSdk 29. Compat.java has the Android 11 window and display calls with their Android 10 counterparts (system UI flags, the
  short-edges cutout mode, the window manager's default display). The rest (exit records, all files access, vibration) checks the version.
- Checked without an Android 10 device: lint's NewApi; every framework reference in the APK's dex files against
  api-versions.xml; every symbol the native libraries import against the NDK's API 29 stubs (only the weak memfd_create is newer).
  On the Thor, a build with Compat's checks forced to the Android 10 side: launcher, a field and the second screen as usual.
- Android 10 keeps no exit records, so a report from there has no tombstone.pb, no anr.txt and no list of how the processes ended.

## The Desert Palace's staircase of light (1.0.67, GitHub #125)
- Map 2221: the stairs (layers 1-3) were drawn every frame, but their material's _Color was black, so an additive layer adds nothing.
- The script puts layers 6 and 7 at 0,0,0. Renderer.material's copy came from Cloner.CloneAsset's MemberwiseClone: a material made while
  running (BGSCENE_DEF's abr_1) shared its Vectors, Textures, Keywords... with its copy, so every layer with that shader went black with
  6 and 7, the candles' glows too. Only file materials (NAsset.Data) were copied properly. Materials and meshes made while running now are too.
- Thor: FF9_TEST_FIELDS=2221:120, FF9_TEST_FIELDS_ONCE=1, FF9_TEST_STORY=9835 shows the stairs at once; the fade that builds them:
  FF9_TEST_STORY=9600, FF9_TEST_SCRIPT=16:23:200. FF9_TRACE_DRAWLOG=2000 logs one frame's draws with each material's colours.
