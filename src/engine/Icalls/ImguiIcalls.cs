// The internal calls of UnityEngine's IMGUI classes, on Gfx/Imgui.cs and ImguiDraw.cs.
using System;
using FF9Engine.Gfx;
using FF9Engine.Native;
using FF9Engine.Scripting;
using UnityEngine;

namespace FF9Engine.Icalls;

static class EventIcalls {
    /// The next Event made is the player's: no data of its own, it reads Gui.Current.
    internal static bool Players;

    static GuiEvent E(Event e) {
        var p = Handles.Ptr(e);
        return p == IntPtr.Zero ? Gui.Current : Handles.Get<GuiEvent>(p);
    }
    [Icall("UnityEngine.Event::Init")] static void Init(Event e) { if (Players) Players = false; else Handles.SetPtr(e, Handles.New(new GuiEvent { Type = EventType.MouseDown })); }
    [Icall("UnityEngine.Event::Cleanup")] static void Cleanup(Event e) { var p = Handles.Ptr(e); Handles.SetPtr(e, IntPtr.Zero); Handles.Free(p); }
    [Icall("UnityEngine.Event::InitCopy")] static void InitCopy(Event e, Event o) => Handles.SetPtr(e, Handles.New(E(o).Copy()));
    [Icall("UnityEngine.Event::InitPtr")] static void InitPtr(Event e, IntPtr p) => Handles.SetPtr(e, Handles.New((p == IntPtr.Zero ? Gui.Current : Handles.Get<GuiEvent>(p)).Copy()));
    [Icall("UnityEngine.Event::get_rawType")] static EventType Raw(Event e) => E(e).Type;
    [Icall("UnityEngine.Event::get_type")] static EventType Type(Event e) => Gui.TypeOf(E(e));
    [Icall("UnityEngine.Event::set_type")] static void SetType(Event e, EventType t) => E(e).Type = t;
    [Icall("UnityEngine.Event::GetTypeForControl")] static EventType TypeFor(Event e, int id) => E(e) == Gui.Current ? Gui.TypeFor(id) : E(e).Type;
    [Icall("UnityEngine.Event::INTERNAL_CALL_Internal_SetMousePosition")] static void SetMouse(Event e, ref Vector2 v) { var d = E(e); d.Mouse = d == Gui.Current ? Gui.ToScreen(v) : v; }
    [Icall("UnityEngine.Event::Internal_GetMousePosition")] static void Mouse(Event e, ref Vector2 v) { var d = E(e); v = d == Gui.Current ? Gui.ToLocal(d.Mouse) : d.Mouse; }
    [Icall("UnityEngine.Event::INTERNAL_CALL_Internal_SetMouseDelta")] static void SetDelta(Event e, ref Vector2 v) => E(e).Delta = v;
    [Icall("UnityEngine.Event::Internal_GetMouseDelta")] static void Delta(Event e, ref Vector2 v) => v = E(e).Delta;
    [Icall("UnityEngine.Event::get_button")] static int Button(Event e) => E(e).Button;
    [Icall("UnityEngine.Event::set_button")] static void SetButton(Event e, int v) => E(e).Button = v;
    [Icall("UnityEngine.Event::get_modifiers")] static EventModifiers Mods(Event e) => E(e).Modifiers;
    [Icall("UnityEngine.Event::set_modifiers")] static void SetMods(Event e, EventModifiers v) => E(e).Modifiers = v;
    [Icall("UnityEngine.Event::get_pressure")] static float Pressure(Event e) => E(e).Pressure;
    [Icall("UnityEngine.Event::set_pressure")] static void SetPressure(Event e, float v) => E(e).Pressure = v;
    [Icall("UnityEngine.Event::get_clickCount")] static int Clicks(Event e) => E(e).Clicks;
    [Icall("UnityEngine.Event::set_clickCount")] static void SetClicks(Event e, int v) => E(e).Clicks = v;
    [Icall("UnityEngine.Event::get_character")] static char Char(Event e) => E(e).Character;
    [Icall("UnityEngine.Event::set_character")] static void SetChar(Event e, char v) => E(e).Character = v;
    [Icall("UnityEngine.Event::get_commandName")] static string Command(Event e) => E(e).Command;
    [Icall("UnityEngine.Event::set_commandName")] static void SetCommand(Event e, string v) => E(e).Command = v ?? "";
    [Icall("UnityEngine.Event::get_keyCode")] static KeyCode Key(Event e) => E(e).Key;
    [Icall("UnityEngine.Event::set_keyCode")] static void SetKey(Event e, KeyCode v) => E(e).Key = v;
    [Icall("UnityEngine.Event::Internal_SetNativeEvent")] static void SetNative(IntPtr p) { }
    [Icall("UnityEngine.Event::Use")] static void Use(Event e) { var d = E(e); if (d.Type is not (EventType.Layout or EventType.Repaint)) d.Type = EventType.Used; }
    [Icall("UnityEngine.Event::PopEvent")] static bool PopEvent(Event e) => false;
    [Icall("UnityEngine.Event::GetEventCount")] static int Count() => 0;
}

static class GuiIcalls {
    static GuiStyleData S(IntPtr p) => Handles.Get<GuiStyleData>(p);

    [Icall("UnityEngine.GUI::INTERNAL_get_color")] static void GetColor(ref Color v) => v = Gui.Color;
    [Icall("UnityEngine.GUI::INTERNAL_set_color")] static void SetColor(ref Color v) => Gui.Color = v;
    [Icall("UnityEngine.GUI::INTERNAL_get_backgroundColor")] static void GetBackground(ref Color v) => v = Gui.Background;
    [Icall("UnityEngine.GUI::INTERNAL_set_backgroundColor")] static void SetBackground(ref Color v) => Gui.Background = v;
    [Icall("UnityEngine.GUI::INTERNAL_get_contentColor")] static void GetContent(ref Color v) => v = Gui.Content;
    [Icall("UnityEngine.GUI::INTERNAL_set_contentColor")] static void SetContent(ref Color v) => Gui.Content = v;
    [Icall("UnityEngine.GUI::get_changed")] static bool Changed() => Gui.Changed;
    [Icall("UnityEngine.GUI::set_changed")] static void SetChanged(bool v) => Gui.Changed = v;
    [Icall("UnityEngine.GUI::get_enabled")] static bool Enabled() => Gui.Enabled;
    [Icall("UnityEngine.GUI::set_enabled")] static void SetEnabled(bool v) => Gui.Enabled = v;
    [Icall("UnityEngine.GUI::Internal_GetTooltip")] static string Tip() => Gui.Tooltip.Length > 0 ? Gui.Tooltip : Gui.LastTooltip;
    [Icall("UnityEngine.GUI::Internal_SetTooltip")] static void SetTip(string v) => Gui.Tooltip = v ?? "";
    [Icall("UnityEngine.GUI::Internal_GetMouseTooltip")] static string MouseTip() => Gui.LastTooltip;
    [Icall("UnityEngine.GUI::get_depth")] static int Depth() => Gui.DepthNow;
    [Icall("UnityEngine.GUI::set_depth")] static void SetDepth(int v) => Gui.DepthNow = v;
    [Icall("UnityEngine.GUI::INTERNAL_CALL_DoLabel")] static void Label(ref Rect r, GUIContent c, IntPtr s) => Gui.Draw(S(s), r, c, false, false, false, false);
    [Icall("UnityEngine.GUI::InitializeGUIClipTexture")] static void ClipTex() { }
    [Icall("UnityEngine.GUI::get_blendMaterial")] static Material Blend() => Gui.Picture;
    [Icall("UnityEngine.GUI::get_blitMaterial")] static Material Blit() => Gui.Picture;
    [Icall("UnityEngine.GUI::INTERNAL_CALL_DoButton")] static bool Button(ref Rect r, GUIContent c, IntPtr s) => Gui.Button(r, c, S(s), Gui.ControlId(0x42544E, FocusType.Native), false);
    [Icall("UnityEngine.GUI::SetNextControlName")] static void Name(string n) => Gui.NextName = n ?? "";
    [Icall("UnityEngine.GUI::GetNameOfFocusedControl")] static string Focused() => Gui.NameOfFocused();
    [Icall("UnityEngine.GUI::FocusControl")] static void Focus(string n) => Gui.Focus(n);
    [Icall("UnityEngine.GUI::INTERNAL_CALL_DoToggle")] static bool Toggle(ref Rect r, int id, bool v, GUIContent c, IntPtr s) => Gui.Button(r, c, S(s), id, v) ? !v : v;
    [Icall("UnityEngine.GUI::get_usePageScrollbars")] static bool PageBars() => true;
    [Icall("UnityEngine.GUI::InternalRepaintEditorWindow")] static void RepaintEditor() { }
    [Icall("UnityEngine.GUI::INTERNAL_CALL_DoModalWindow")] static Rect Modal(int id, ref Rect r, GUI.WindowFunction f, GUIContent c, GUIStyle s, GUISkin k) => Gui.DoWindow(id, r, f, c, s, k, true, true);
    [Icall("UnityEngine.GUI::INTERNAL_CALL_DoWindow")] static Rect Window(int id, ref Rect r, GUI.WindowFunction f, GUIContent c, GUIStyle s, GUISkin k, bool force) => Gui.DoWindow(id, r, f, c, s, k, force, false);
    [Icall("UnityEngine.GUI::INTERNAL_CALL_DragWindow")] static void Drag(ref Rect r) => Gui.DragWindow(r);
    [Icall("UnityEngine.GUI::BringWindowToFront")] static void Front(int id) => Gui.OrderWindow(id, true);
    [Icall("UnityEngine.GUI::BringWindowToBack")] static void Back(int id) => Gui.OrderWindow(id, false);
    [Icall("UnityEngine.GUI::FocusWindow")] static void FocusWindow(int id) => Gui.OrderWindow(id, true);
    [Icall("UnityEngine.GUI::UnfocusWindow")] static void Unfocus() { }
    [Icall("UnityEngine.GUI::Internal_BeginWindows")] static void BeginWindows() { }
    [Icall("UnityEngine.GUI::Internal_EndWindows")] static void EndWindows() { }
    [Icall("UnityEngine.GUILayoutUtility::Internal_GetWindowRect")] static Rect WindowRect(int id) => Gui.WindowRect(id);
    [Icall("UnityEngine.GUILayoutUtility::INTERNAL_CALL_Internal_MoveWindow")] static void MoveWindow(int id, ref Rect r) => Gui.MoveWindow(id, r);
    [Icall("UnityEngine.GUILayoutUtility::GetWindowsBounds")] static Rect Bounds() => new(0, 0, Display.Width / Gui.Zoom, Display.Height / Gui.Zoom);
    [Icall("UnityEngine.GUISettings::Internal_GetCursorFlashSpeed")] static float Flash() => 1;

    // ---- GUIUtility ----
    static string clipboard = "";
    static bool mouseUsed, textInput;
    [Icall("UnityEngine.GUIUtility::Internal_GetPixelsPerPoint")] static float Points() => 1;
    [Icall("UnityEngine.GUIUtility::GetControlID")] static int Id(int hint, FocusType f) => Gui.ControlId(hint, f);
    [Icall("UnityEngine.GUIUtility::INTERNAL_CALL_Internal_GetNextControlID2")] static int Id2(int hint, FocusType f, ref Rect r) => Gui.ControlId(hint, f);
    [Icall("UnityEngine.GUIUtility::GetPermanentControlID")] static int Permanent() => Gui.PermanentId();
    [Icall("UnityEngine.GUIUtility::Internal_GetHotControl")] static int Hot() => Gui.Hot;
    [Icall("UnityEngine.GUIUtility::Internal_SetHotControl")] static void SetHot(int v) => Gui.Hot = v;
    [Icall("UnityEngine.GUIUtility::UpdateUndoName")] static void Undo() { }
    [Icall("UnityEngine.GUIUtility::get_keyboardControl")] static int Keyboard() => Gui.Keyboard;
    [Icall("UnityEngine.GUIUtility::set_keyboardControl")] static void SetKeyboard(int v) => Gui.Keyboard = v;
    [Icall("UnityEngine.GUIUtility::SetDidGUIWindowsEatLastEvent")] static void Ate(bool v) { }
    [Icall("UnityEngine.GUIUtility::get_systemCopyBuffer")] static string Copied() => clipboard;
    [Icall("UnityEngine.GUIUtility::set_systemCopyBuffer")] static void Copy(string v) => clipboard = v ?? "";
    [Icall("UnityEngine.GUIUtility::Internal_GetDefaultSkin")] static GUISkin Skin(int mode) => Gui.DefaultSkin();
    [Icall("UnityEngine.GUIUtility::Internal_GetBuiltinSkin")] static UnityEngine.Object Builtin(int skin) => Gui.DefaultSkin();
    [Icall("UnityEngine.GUIUtility::Internal_ExitGUI")] static void Exit() { }
    [Icall("UnityEngine.GUIUtility::Internal_GetGUIDepth")] static int Level() => Gui.Level;
    [Icall("UnityEngine.GUIUtility::get_mouseUsed")] static bool MouseUsed() => mouseUsed;
    [Icall("UnityEngine.GUIUtility::set_mouseUsed")] static void SetMouseUsed(bool v) => mouseUsed = v;
    [Icall("UnityEngine.GUIUtility::get_hasModalWindow")] static bool HasModal() => Gui.HasModal;
    [Icall("UnityEngine.GUIUtility::get_textFieldInput")] static bool TextInput() => textInput;
    [Icall("UnityEngine.GUIUtility::set_textFieldInput")] static void SetTextInput(bool v) => textInput = v;

    // ---- GUIClip ----
    static Rect Between(Vector2 a, Vector2 b) => new(a.x, a.y, b.x - a.x, b.y - a.y);
    [Icall("UnityEngine.GUIClip::INTERNAL_CALL_Push")] static void Push(ref Rect r, ref Vector2 scroll, ref Vector2 render, bool reset) => Gui.Push(r, scroll, render);
    [Icall("UnityEngine.GUIClip::Pop")] static void Pop() => Gui.Pop();
    [Icall("UnityEngine.GUIClip::GetTopRect")] static Rect TopRect() => Gui.TopRect;
    [Icall("UnityEngine.GUIClip::get_enabled")] static bool ClipOn() => Gui.Level > 0;
    [Icall("UnityEngine.GUIClip::INTERNAL_CALL_Unclip_Vector2")] static void Unclip(ref Vector2 p) => p = Gui.ToScreen(p);
    [Icall("UnityEngine.GUIClip::INTERNAL_get_topmostRect")] static void Topmost(ref Rect r) => r = Gui.Topmost;
    [Icall("UnityEngine.GUIClip::INTERNAL_CALL_Unclip_Rect")] static void UnclipRect(ref Rect r) => r = Between(Gui.ToScreen(new Vector2(r.x, r.y)), Gui.ToScreen(new Vector2(r.x + r.width, r.y + r.height)));
    [Icall("UnityEngine.GUIClip::INTERNAL_CALL_Clip_Vector2")] static void Clip(ref Vector2 p) => p = Gui.ToLocal(p);
    [Icall("UnityEngine.GUIClip::INTERNAL_CALL_Internal_Clip_Rect")] static void ClipRect(ref Rect r) => r = Between(Gui.ToLocal(new Vector2(r.x, r.y)), Gui.ToLocal(new Vector2(r.x + r.width, r.y + r.height)));
    [Icall("UnityEngine.GUIClip::Reapply")] static void Reapply() => Gui.Place();
    [Icall("UnityEngine.GUIClip::GetMatrix")] static Matrix4x4 GetMatrix() => Gui.Matrix;
    [Icall("UnityEngine.GUIClip::INTERNAL_CALL_SetMatrix")] static void SetMatrix(ref Matrix4x4 m) { Gui.Matrix = m; Gui.Place(); }
    [Icall("UnityEngine.GUIClip::INTERNAL_get_visibleRect")] static void VisibleRect(ref Rect r) => r = Gui.Visible;
    [Icall("UnityEngine.GUIClip::Internal_GetAbsoluteMousePosition")] static void AbsMouse(ref Vector2 p) => p = Gui.Current.Mouse;
}

static class GuiStyleIcalls {
    static GuiStyleData D(GUIStyle s) => Handles.Data<GuiStyleData>(s);
    static GuiStyleData S(IntPtr p) => Handles.Get<GuiStyleData>(p);
    static GuiStateData St(GUIStyleState s) => Handles.Data<GuiStateData>(s);

    [Icall("UnityEngine.GUIStyleState::Init")] static void StateInit(GUIStyleState s) => Handles.SetPtr(s, Handles.New(new GuiStateData()));
    [Icall("UnityEngine.GUIStyleState::Cleanup")] static void StateCleanup(GUIStyleState s) { var p = Handles.Ptr(s); Handles.SetPtr(s, IntPtr.Zero); Handles.Free(p); }
    [Icall("UnityEngine.GUIStyleState::SetBackgroundInternal")] static void SetBackground(GUIStyleState s, Texture2D t) => St(s).Background = t;
    [Icall("UnityEngine.GUIStyleState::GetBackgroundInternal")] static Texture2D? GetBackground(GUIStyleState s) => St(s).Background;
    [Icall("UnityEngine.GUIStyleState::INTERNAL_get_textColor")] static void GetText(GUIStyleState s, ref Color c) => c = St(s).Text;
    [Icall("UnityEngine.GUIStyleState::INTERNAL_set_textColor")] static void SetText(GUIStyleState s, ref Color c) => St(s).Text = c;

    [Icall("UnityEngine.GUIStyle::Init")] static void Init(GUIStyle s) => Handles.SetPtr(s, Handles.New(new GuiStyleData()));
    [Icall("UnityEngine.GUIStyle::InitCopy")] static void InitCopy(GUIStyle s, GUIStyle o) { var d = new GuiStyleData(); d.CopyFrom(D(o)); Handles.SetPtr(s, Handles.New(d)); }
    [Icall("UnityEngine.GUIStyle::Cleanup")] static void Cleanup(GUIStyle s) { var p = Handles.Ptr(s); if (p == IntPtr.Zero) return; S(p)?.Free(); Handles.SetPtr(s, IntPtr.Zero); Handles.Free(p); }
    [Icall("UnityEngine.GUIStyle::get_name")] static string Name(GUIStyle s) => D(s).Name;
    [Icall("UnityEngine.GUIStyle::set_name")] static void SetName(GUIStyle s, string v) => D(s).Name = v ?? "";
    [Icall("UnityEngine.GUIStyle::GetStyleStatePtr")] static IntPtr StatePtr(GUIStyle s, int i) => D(s).StatePtr(i);
    [Icall("UnityEngine.GUIStyle::AssignStyleState")] static void AssignState(GUIStyle s, int i, IntPtr p) { var o = Handles.Get<GuiStateData>(p); var d = D(s).States[i]; d.Background = o.Background; d.Text = o.Text; }
    [Icall("UnityEngine.GUIStyle::GetRectOffsetPtr")] static IntPtr OffsetPtr(GUIStyle s, int i) => D(s).OffsetPtr(i);
    [Icall("UnityEngine.GUIStyle::AssignRectOffset")] static void AssignOffset(GUIStyle s, int i, IntPtr p) => D(s).Set(i, Handles.Get<RectOffsetData>(p));
    [Icall("UnityEngine.GUIStyle::get_imagePosition")] static ImagePosition Image(GUIStyle s) => D(s).Image;
    [Icall("UnityEngine.GUIStyle::set_imagePosition")] static void SetImage(GUIStyle s, ImagePosition v) => D(s).Image = v;
    [Icall("UnityEngine.GUIStyle::get_alignment")] static TextAnchor Align(GUIStyle s) => D(s).Align;
    [Icall("UnityEngine.GUIStyle::set_alignment")] static void SetAlign(GUIStyle s, TextAnchor v) => D(s).Align = v;
    [Icall("UnityEngine.GUIStyle::get_wordWrap")] static bool Wrap(GUIStyle s) => D(s).Wrap;
    [Icall("UnityEngine.GUIStyle::set_wordWrap")] static void SetWrap(GUIStyle s, bool v) => D(s).Wrap = v;
    [Icall("UnityEngine.GUIStyle::get_clipping")] static TextClipping Clip(GUIStyle s) => D(s).Clip;
    [Icall("UnityEngine.GUIStyle::set_clipping")] static void SetClip(GUIStyle s, TextClipping v) => D(s).Clip = v;
    [Icall("UnityEngine.GUIStyle::INTERNAL_get_contentOffset")] static void Offset(GUIStyle s, ref Vector2 v) => v = D(s).Offset;
    [Icall("UnityEngine.GUIStyle::INTERNAL_set_contentOffset")] static void SetOffset(GUIStyle s, ref Vector2 v) => D(s).Offset = v;
    [Icall("UnityEngine.GUIStyle::INTERNAL_get_Internal_clipOffset")] static void ClipOffset(GUIStyle s, ref Vector2 v) => v = D(s).ClipOffset;
    [Icall("UnityEngine.GUIStyle::INTERNAL_set_Internal_clipOffset")] static void SetClipOffset(GUIStyle s, ref Vector2 v) => D(s).ClipOffset = v;
    [Icall("UnityEngine.GUIStyle::get_fixedWidth")] static float FixedWidth(GUIStyle s) => D(s).FixedW;
    [Icall("UnityEngine.GUIStyle::set_fixedWidth")] static void SetFixedWidth(GUIStyle s, float v) => D(s).FixedW = v;
    [Icall("UnityEngine.GUIStyle::get_fixedHeight")] static float FixedHeight(GUIStyle s) => D(s).FixedH;
    [Icall("UnityEngine.GUIStyle::set_fixedHeight")] static void SetFixedHeight(GUIStyle s, float v) => D(s).FixedH = v;
    [Icall("UnityEngine.GUIStyle::get_stretchWidth")] static bool StretchWidth(GUIStyle s) => D(s).StretchW;
    [Icall("UnityEngine.GUIStyle::set_stretchWidth")] static void SetStretchWidth(GUIStyle s, bool v) => D(s).StretchW = v;
    [Icall("UnityEngine.GUIStyle::get_stretchHeight")] static bool StretchHeight(GUIStyle s) => D(s).StretchH;
    [Icall("UnityEngine.GUIStyle::set_stretchHeight")] static void SetStretchHeight(GUIStyle s, bool v) => D(s).StretchH = v;
    [Icall("UnityEngine.GUIStyle::Internal_GetLineHeight")] static float LineHeight(IntPtr s) => Gui.LineHeight(S(s));
    [Icall("UnityEngine.GUIStyle::SetFontInternal")] static void SetFont(GUIStyle s, Font f) => D(s).Font = f;
    [Icall("UnityEngine.GUIStyle::GetFontInternal")] static Font? GetFont(GUIStyle s) => D(s).Font;
    [Icall("UnityEngine.GUIStyle::get_fontSize")] static int FontSize(GUIStyle s) => D(s).Size;
    [Icall("UnityEngine.GUIStyle::set_fontSize")] static void SetFontSize(GUIStyle s, int v) => D(s).Size = v;
    [Icall("UnityEngine.GUIStyle::get_fontStyle")] static FontStyle GetStyle(GUIStyle s) => D(s).Style;
    [Icall("UnityEngine.GUIStyle::set_fontStyle")] static void SetStyle(GUIStyle s, FontStyle v) => D(s).Style = v;
    [Icall("UnityEngine.GUIStyle::get_richText")] static bool Rich(GUIStyle s) => D(s).Rich;
    [Icall("UnityEngine.GUIStyle::set_richText")] static void SetRich(GUIStyle s, bool v) => D(s).Rich = v;

    /// Mirrors of UnityEngine's internal argument structs (same field order).
    public struct DrawArgs { public IntPtr target; public Rect position; public int isHover, isActive, on, hasKeyboardFocus; }
    public struct SelectArgs {
        public IntPtr target; public Rect position; public int firstPos, lastPos; public Color cursorColor, selectionColor;
        public int isHover, isActive, on, hasKeyboardFocus, drawSelectionAsComposition;
    }

    [Icall("UnityEngine.GUIStyle::Internal_Draw")] static void Draw(GUIContent c, ref DrawArgs a) => Gui.Draw(S(a.target), a.position, c, a.isHover != 0, a.isActive != 0, a.on != 0, a.hasKeyboardFocus != 0);
    [Icall("UnityEngine.GUIStyle::INTERNAL_CALL_Internal_Draw2")] static void Draw2(IntPtr s, ref Rect r, GUIContent c, int id, bool on) => Gui.DrawFor(S(s), r, c, id, on);
    [Icall("UnityEngine.GUIStyle::INTERNAL_CALL_Internal_DrawPrefixLabel")] static void DrawPrefix(IntPtr s, ref Rect r, GUIContent c, int id, bool on) => Gui.DrawFor(S(s), r, c, id, on);
    [Icall("UnityEngine.GUIStyle::Internal_GetCursorFlashOffset")] static float FlashOffset() => 0;
    [Icall("UnityEngine.GUIStyle::INTERNAL_CALL_Internal_DrawCursor")] static void Cursor(IntPtr s, ref Rect r, GUIContent c, int pos, ref Color col) => Gui.Cursor(S(s), r, c, pos, col);
    [Icall("UnityEngine.GUIStyle::Internal_DrawWithTextSelection")]
    static void DrawSelection(GUIContent c, ref SelectArgs a) => Gui.Draw(S(a.target), a.position, c, a.isHover != 0, a.isActive != 0, a.on != 0, a.hasKeyboardFocus != 0, a.firstPos, a.lastPos, a.selectionColor);
    [Icall("UnityEngine.GUIStyle::SetDefaultFont")] static void DefaultFont(Font f) => Gui.SkinFont = f;
    [Icall("UnityEngine.GUIStyle::INTERNAL_CALL_Internal_GetCursorPixelPosition")] static void CursorPos(IntPtr s, ref Rect r, GUIContent c, int i, ref Vector2 ret) => ret = Gui.CursorAt(S(s), r, c, i);
    [Icall("UnityEngine.GUIStyle::INTERNAL_CALL_Internal_GetCursorStringIndex")] static int CursorIndex(IntPtr s, ref Rect r, GUIContent c, ref Vector2 p) => Gui.CursorFrom(S(s), r, c, p);
    [Icall("UnityEngine.GUIStyle::Internal_GetNumCharactersThatFitWithinWidth")] static int Fit(IntPtr s, string t, float w) => Gui.Fit(S(s), t, w);
    [Icall("UnityEngine.GUIStyle::Internal_CalcSize")] static void CalcSize(IntPtr s, GUIContent c, ref Vector2 ret) => ret = Gui.Size(S(s), c);
    [Icall("UnityEngine.GUIStyle::Internal_CalcHeight")] static float CalcHeight(IntPtr s, GUIContent c, float w) => Gui.Size(S(s), c, S(s).Wrap ? w : float.MaxValue).y;
    [Icall("UnityEngine.GUIStyle::Internal_CalcMinMaxWidth")]
    static void MinMaxWidth(IntPtr s, GUIContent c, ref float min, ref float max) { max = Gui.Size(S(s), c).x; min = S(s).Wrap ? Math.Min(max, Gui.LongestWord(S(s), c)) : max; }
}
