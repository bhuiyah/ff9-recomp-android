// IMGUI (OnGUI; GitHub #92: the overlay of a multiplayer mod). GUI, GUILayout and TextEditor are C# in the
// game's UnityEngine.dll; here is what the player does below them: events, clipping, control ids, windows
// and the loop: each frame Layout, the touch's events and Repaint go to every behaviour with an OnGUI. The
// game's own OnGUI scripts are debug views and stay off, as they always were here (Own). Touches on
// the game's picture are the mouse (the game itself doesn't get them); a text field asks for Android's keyboard as the naming screen does (Core/TextInput.cs). Styles and
// text are in ImguiDraw.cs, the internal calls in Icalls/ImguiIcalls.cs.
// FF9_TEST_IMGUI=1 (tests): a page with one of each control (GuiTest, in ImguiDraw.cs).
using System;
using System.Collections.Generic;
using System.Linq;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Text;
using FF9Engine.Core;
using FF9Engine.Icalls;
using FF9Engine.Native;
using FF9Engine.Scripting;
using UnityEngine;
using Display = FF9Engine.Icalls.Display;

namespace FF9Engine.Gfx;

public sealed class GuiEvent {
    public EventType Type = EventType.Ignore;
    public Vector2 Mouse, Delta;        // Mouse: on the screen, from the top left
    public int Button, Clicks;
    public EventModifiers Modifiers;
    public float Pressure;
    public char Character;
    public string Command = "";
    public KeyCode Key;
    public GuiEvent Copy() => (GuiEvent)MemberwiseClone();
}

public static partial class Gui {
    // OnGUI in Memoria's own code: debug views (GUILayout menus, labels), and NGUI's keyboard
    static readonly HashSet<string> Own = new(StringComparer.Ordinal) {
        "BattleMapCameraController", "BattleUI", "BundleScene", "BundleSceneIOS", "ConfigUI", "DebugRectAroundObject", "DebugRectAroundObjectFactory",
        "FieldMapEditor", "FieldMapUIButton", "GOConfigSliderMinMax", "GUIManager", "GenQuad", "HonoBehavior", "HonoBehaviorSystem", "HonoEventObjectLabel",
        "HonoluluBattleMain", "HonoluluFieldMain", "MainMenuUI", "MemoriaConfigurationMenu", "MovieTestScript", "NGUIDebug", "OSDLogger", "OnScreenLog",
        "OverlayBoosterUI", "ProfileStats", "QuadMistDebugGui", "QuadMistDebugMenu", "SceneDirector", "SharedDataSerializerDebugUI", "SoundView",
        "SpecialEffectView", "SystemInfoScene", "UIInput", "UIInputOnGUI", "WMBeeMenu", "XInputTestCS" };

    const BindingFlags F = BindingFlags.Static | BindingFlags.NonPublic | BindingFlags.Public;
    static readonly Dictionary<Type, bool> runs = new();

    static bool RunsFor(NMonoBehaviour b) {
        if (b.Methods.OnGUI == null || b.Managed == null) return false;
        var t = b.Managed.GetType();
        if (!runs.TryGetValue(t, out bool r)) {
            runs[t] = r = !Own.Contains(b.Methods.OnGUI.DeclaringType!.Name);
            if (r) Log.Info($"OnGUI: {t.FullName}");
        }
        return r && b.Enabled && b.GameObject.ActiveInHierarchy && Registry.Get(b.Managed) == b;
    }

    /// What one behaviour's OnGUI left for the next event.
    sealed class State { public readonly List<(int hint, FocusType focus, int id)> Ids = new(); public int At, Depth; public long Frame; }
    static readonly Dictionary<NMonoBehaviour, State> states = new();
    static State? now;
    static int nextId = 1;

    // the state GUI.* and GUIUtility.* read
    public static Color Color, Background, Content;
    public static bool Enabled = true, Changed;
    public static int DepthNow { get => now?.Depth ?? 0; set { if (now != null) now.Depth = value; } }
    public static string Tooltip = "", LastTooltip = "", NextName = "", FocusName = "";
    static readonly Dictionary<string, int> named = new();
    public static int Hot, Keyboard, Level;
    public static Matrix4x4 Matrix = M.Identity;
    public static GuiEvent Current = new();
    static readonly Event managedEvent = MakeEvent();
    static Event MakeEvent() { EventIcalls.Players = true; return new Event(); }     // it reads Current

    // ---- clipping: rects on the (untransformed) screen; local = screen - Offset ----
    struct ClipRect { public Rect Area, Screen; public Vector2 Offset; }
    static readonly List<ClipRect> clips = new();
    static ClipRect Top => clips.Count > 0 ? clips[^1] : new ClipRect { Area = new Rect(0, 0, W, H), Screen = new Rect(0, 0, W, H) };

    static Rect Cross(Rect a, Rect b) {
        float x0 = Math.Max(a.x, b.x), y0 = Math.Max(a.y, b.y), x1 = Math.Min(a.x + a.width, b.x + b.width), y1 = Math.Min(a.y + a.height, b.y + b.height);
        return new Rect(x0, y0, Math.Max(0, x1 - x0), Math.Max(0, y1 - y0));
    }

    public static void Push(Rect r, Vector2 scroll, Vector2 render) {
        var t = Top;
        var s = new Rect(r.x + t.Offset.x, r.y + t.Offset.y, r.width, r.height);
        clips.Add(new ClipRect { Area = Cross(t.Area, s), Screen = s, Offset = new Vector2(s.x + scroll.x + render.x, s.y + scroll.y + render.y) });
        Place();
    }
    public static void Pop() { if (clips.Count > 0) clips.RemoveAt(clips.Count - 1); Place(); }
    public static Rect Visible { get { var t = Top; return new Rect(t.Area.x - t.Offset.x, t.Area.y - t.Offset.y, t.Area.width, t.Area.height); } }
    public static Rect TopRect { get { var t = Top; return new Rect(t.Screen.x - t.Offset.x, t.Screen.y - t.Offset.y, t.Screen.width, t.Screen.height); } }
    public static Rect Topmost => clips.Count > 0 ? clips[0].Area : Top.Area;

    public static Vector2 ToScreen(Vector2 p) { var o = Top.Offset; var v = M.MulPoint(Matrix, new Vector3(p.x + o.x, p.y + o.y, 0)); return new Vector2(v.x, v.y); }
    public static Vector2 ToLocal(Vector2 s) { var v = M.MulPoint(M.Inverse(Matrix), new Vector3(s.x, s.y, 0)); var o = Top.Offset; return new Vector2(v.x - o.x, v.y - o.y); }

    static bool drawing;

    /// Settings > Display > Mod overlay size (FF9_GUI_SCALE, percent): OnGUI sees a screen that much smaller, Screen's size
    /// and the cameras' screen points included, and what it draws is made larger.
    public static readonly float Zoom = int.TryParse(Environment.GetEnvironmentVariable("FF9_GUI_SCALE"), out int pct) ? Math.Clamp(pct, 100, 300) / 100f : 1;
    static float W => Display.Width / Zoom;
    static float H => Display.Height / Zoom;
    /// Zoom while an OnGUI runs, else 1.
    public static float ZoomNow => Level > 0 ? Zoom : 1;

    /// The GL state for what is drawn next: the matrix and clip in force (also for Graphics.DrawTexture,
    /// which GUI.DrawTexture calls).
    public static void Place() {
        if (!drawing) return;
        var t = Top;
        var at = M.Identity; at.m03 = t.Offset.x; at.m13 = t.Offset.y;
        Pipeline.Model = M.Mul(Matrix, at);
        Scissor(t.Area);
    }

    static void Scissor(Rect a) {
        float x0 = float.MaxValue, y0 = float.MaxValue, x1 = float.MinValue, y1 = float.MinValue;
        for (int i = 0; i < 4; i++) {
            var v = M.MulPoint(Matrix, new Vector3(a.x + (i & 1) * a.width, a.y + (i >> 1) * a.height, 0));
            x0 = Math.Min(x0, v.x); y0 = Math.Min(y0, v.y); x1 = Math.Max(x1, v.x); y1 = Math.Max(y1, v.y);
        }
        float kx = Device.Width / W, ky = Device.Height / H;
        int l = (int)MathF.Floor(x0 * kx), r = (int)MathF.Ceiling(x1 * kx), top = (int)MathF.Floor(y0 * ky), b = (int)MathF.Ceiling(y1 * ky);
        l = Math.Clamp(l, 0, Device.Width); r = Math.Clamp(r, 0, Device.Width); top = Math.Clamp(top, 0, Device.Height); b = Math.Clamp(b, 0, Device.Height);
        GL.glEnable(GL.SCISSOR_TEST);
        GL.glScissor(l, Device.Height - b, Math.Max(0, r - l), Math.Max(0, b - top));
    }

    // ---- control ids: the same from event to event, found by hint from where the last one was ----
    public static int ControlId(int hint, FocusType focus) {
        if (now == null) return -1;
        for (int i = now.At; i < now.Ids.Count; i++)
            if (now.Ids[i].hint == hint && now.Ids[i].focus == focus) { now.At = i + 1; return Named(now.Ids[i].id); }
        int id = ++nextId;
        now.Ids.Insert(now.At++, (hint, focus, id));
        return Named(id);
    }
    static int Named(int id) {
        if (NextName.Length > 0) { named[NextName] = id; if (FocusName == NextName) { Keyboard = id; FocusName = ""; } NextName = ""; }
        return id;
    }
    public static int PermanentId() => ++nextId;
    public static string NameOfFocused() { if (Keyboard != 0) foreach (var kv in named) if (kv.Value == Keyboard) return kv.Key; return ""; }
    public static void Focus(string? name) { if (string.IsNullOrEmpty(name)) Keyboard = 0; else if (named.TryGetValue(name!, out int id)) Keyboard = id; else FocusName = name!; }

    // ---- windows ----
    sealed class Window {
        public int Id, Order; public Rect R; public GUI.WindowFunction Func = null!; public GUIContent Title = null!; public GUIStyle Style = null!; public GUISkin? Skin;
        public bool Force, Modal, Moved; public long Frame; public NMonoBehaviour? Owner; public State S = new(); public float GrabX, GrabY;
    }
    static readonly Dictionary<int, Window> windows = new();
    static Window? inWindow;
    static int windowOrder;
    static IEnumerable<Window> Shown => windows.Values.Where(w => w.Frame >= Clock.Frame - 1 && w.Owner is { } o && Registry.Get(o.Managed) == o);
    public static bool HasModal => Shown.Any(w => w.Modal);

    public static Rect DoWindow(int id, Rect r, GUI.WindowFunction f, GUIContent title, GUIStyle style, GUISkin? skin, bool force, bool modal) {
        if (!windows.TryGetValue(id, out var w)) windows[id] = w = new Window { Id = id, Order = ++windowOrder };
        else if (w.Moved) { w.Moved = false; r.x = w.R.x; r.y = w.R.y; }
        w.R = r; w.Func = f; w.Title = new GUIContent(title); w.Style = style; w.Skin = skin; w.Force = force; w.Modal = modal; w.Owner = owner; w.Frame = Clock.Frame;
        return r;
    }
    public static Rect WindowRect(int id) => windows.TryGetValue(id, out var w) ? w.R : new Rect();
    public static void MoveWindow(int id, Rect r) { if (windows.TryGetValue(id, out var w)) { w.R = r; w.Moved = true; } }
    public static void OrderWindow(int id, bool front) { if (windows.TryGetValue(id, out var w)) w.Order = front ? ++windowOrder : windows.Values.Min(x => x.Order) - 1; }

    public static void DragWindow(Rect bar) {
        if (inWindow is not { } w) return;
        int id = ControlId(0x44524157, FocusType.Passive);
        var e = Current;
        switch (TypeFor(id)) {
            case EventType.MouseDown when Hot == 0 && bar.Contains(ToLocal(e.Mouse)): Hot = id; w.GrabX = e.Mouse.x - w.R.x; w.GrabY = e.Mouse.y - w.R.y; e.Type = EventType.Used; break;
            case EventType.MouseDrag when Hot == id: w.R = new Rect(e.Mouse.x - w.GrabX, e.Mouse.y - w.GrabY, w.R.width, w.R.height); w.Moved = true; e.Type = EventType.Used; break;
            case EventType.MouseUp when Hot == id: Hot = 0; e.Type = EventType.Used; break;
        }
    }

    delegate void CallWindow(GUI.WindowFunction func, int id, GUISkin? skin, int forceRect, float width, float height, GUIStyle style);
    static readonly CallWindow callWindow = (CallWindow)typeof(GUI).GetMethod("CallWindowDelegate", F)!.CreateDelegate(typeof(CallWindow));

    static void RunWindow(Window w) {
        var keep = now;
        now = w.S; now.At = 0; inWindow = w;
        try {
            Reset();
            begin(0, w.Id, 1);
            if (Current.Type == EventType.Repaint) w.Style.Draw(w.R, w.Title, false, false, false, false);
            Push(w.R, default, default);
            callWindow(w.Func, w.Id, w.Skin, w.Force ? 1 : 0, w.R.width, w.R.height, w.Style);
        } catch (Exception ex) { Report(ex, "window " + w.Id); }
        finally { clips.Clear(); inWindow = null; now = keep; }
        // a touch in a window is the window's, whether or not anything in it took it
        if (Current.Type == EventType.MouseDown) { Keyboard = 0; Current.Type = EventType.Used; }
    }

    // ---- the player's part ----
    static readonly Action<int, int, int> begin = (Action<int, int, int>)typeof(GUIUtility).GetMethod("BeginGUI", F)!.CreateDelegate(typeof(Action<int, int, int>));
    static readonly Action<int> end = (Action<int>)typeof(GUIUtility).GetMethod("EndGUI", F)!.CreateDelegate(typeof(Action<int>));
    static NMonoBehaviour? owner;
    static Vector2 lastMouse;
    public static bool Finger;          // on the screen now
    static double lastClick;
    static int clicks;
    static readonly Queue<GuiEvent> typed = new();
    static NMonoBehaviour[] found = Array.Empty<NMonoBehaviour>();

    static void Reset() { Color = Background = Content = new Color(1, 1, 1, 1); Enabled = true; Matrix = M.Identity; clips.Clear(); NextName = ""; Place(); }

    static void Report(Exception ex, string where) {
        if (ex is TargetInvocationException { InnerException: { } i }) ex = i;
        if (ex.GetType().Name != "ExitGUIException") Log.Exception(ex, where);      // GUIUtility.ExitGUI: the end of this event
    }

    static void Send(GuiEvent e) {
        Current = e;
        Event.current = managedEvent;
        Tooltip = "";
        bool mouse = e.Type is EventType.MouseDown or EventType.MouseUp or EventType.MouseDrag, repaint = e.Type == EventType.Repaint;
        if (mouse)      // windows first, the front one first; the rest sees nothing of a touch in a window
            foreach (var w in Shown.OrderByDescending(w => w.Modal).ThenByDescending(w => w.Order).ToArray()) {
                if (!(Hot != 0 ? w.S.Ids.Any(i => i.id == Hot) : w.Modal || w.R.Contains(e.Mouse))) continue;
                if (e.Type == EventType.MouseDown) w.Order = ++windowOrder;
                owner = w.Owner; Level++;
                try { RunWindow(w); } finally { Level--; owner = null; }
                break;
            }
        // back to front when drawing (a higher GUI.depth is further back), front to back for the rest
        var order = repaint || e.Type == EventType.Layout ? found.OrderByDescending(b => states[b].Depth) : found.OrderBy(b => states[b].Depth);
        foreach (var b in order.ToArray()) {
            if (e.Type == EventType.Used || Registry.Get(b.Managed) != b) continue;
            owner = b;
            now = states[b]; now.At = 0;
            Level++;
            try {
                Reset();
                begin(0, b.Id, 1);
                ScriptMethods.Call(b, b.Methods.OnGUI);
                clips.Clear();
                end(1);
                if (!mouse && e.Type != EventType.Used)
                    foreach (var w in Shown.Where(w => w.Owner == b).OrderBy(w => w.Modal).ThenBy(w => w.Order).ToArray()) RunWindow(w);
            } catch (Exception ex) { Report(ex, b.Managed!.GetType().Name + ".OnGUI"); }
            finally { Level--; now = null; owner = null; }
        }
        if (repaint) LastTooltip = Tooltip;
    }

    static readonly bool test = Environment.GetEnvironmentVariable("FF9_TEST_IMGUI") != null;
    static bool tested;

    /// Once a frame, after the cameras.
    public static void OnGUI() {
        if (test && !tested && Player.LastSceneLoaded == "FieldMap") {
            tested = true;
            var go = new GameObject("GuiTest");
            UnityEngine.Object.DontDestroyOnLoad(go);
            go.AddComponent<GuiTest>();
        }
        var gui = Player.WithGui;
        found = gui.Length == 0 ? gui : gui.Where(RunsFor).ToArray();
        if (found.Length > 0 != shown) ff9_gui_shown((shown = !shown) ? 1 : 0);
        if (found.Length == 0) { Keyboard = 0; KeyboardTick(); return; }
        foreach (var b in found) { if (!states.TryGetValue(b, out var s)) states[b] = s = new State(); s.Frame = Clock.Frame; }
        if (Clock.Frame % 600 == 0) foreach (var k in states.Where(s => s.Value.Frame < Clock.Frame - 600).Select(s => s.Key).ToArray()) states.Remove(k);

        var events = new List<GuiEvent>();
        GuiEvent E(EventType t) => new() { Type = t, Mouse = lastMouse, Clicks = clicks };
        int n;
        unsafe { fixed (float* p = touched) n = ff9_touch_take(p, touched.Length / 3); }
        for (int i = 0; i < n; i++) {
            var m = new Vector2(touched[i * 3] * W, touched[i * 3 + 1] * H);
            var d = new Vector2(m.x - lastMouse.x, m.y - lastMouse.y);
            lastMouse = m;
            int what = (int)touched[i * 3 + 2];
            if (what == 0) {
                clicks = Clock.Unscaled - lastClick < 0.4 && Math.Abs(d.x) + Math.Abs(d.y) < 40 ? clicks + 1 : 1;
                lastClick = Clock.Unscaled;
                Finger = true;
                events.Add(E(EventType.MouseDown));
            } else if (what == 1 && Finger && (d.x != 0 || d.y != 0)) { var e = E(EventType.MouseDrag); e.Delta = d; events.Add(e); }
            else if (what == 2 && Finger) { Finger = false; events.Add(E(EventType.MouseUp)); }
        }
        while (typed.Count > 0) { var t = typed.Dequeue(); t.Mouse = lastMouse; events.Add(t); }

        var gl = (Pipeline.Model, Pipeline.View, Pipeline.Proj);
        try {
            foreach (var e in events) {
                var was = e.Type;
                Send(E(EventType.Layout)); Send(e);
                if (was == EventType.MouseDown && e.Type == EventType.Used && Keyboard != 0 && Hot == Keyboard) askAgain = true;
                if (was == EventType.MouseUp) Hot = 0;      // a control that has gone never lets go itself
            }
            Send(E(EventType.Layout));
            RenderTargets.Set(null);
            GL.glViewport(0, 0, Device.Width, Device.Height);
            Pipeline.Proj = MathIcallsPublic.Ortho(0, W, H, 0, -100, 100);
            Pipeline.View = M.Identity;
            drawing = true;
            Send(E(EventType.Repaint));
        } finally {
            drawing = false;
            (Pipeline.Model, Pipeline.View, Pipeline.Proj) = gl;
            GL.glDisable(GL.SCISSOR_TEST);
            clips.Clear(); Matrix = M.Identity; now = null;
        }
        KeyboardTick();
    }

    // ---- Android's keyboard for GUI.TextField ----
    [DllImport("__Internal")] static extern void ff9_text_open([MarshalAs(UnmanagedType.LPUTF8Str)] string current);
    [DllImport("__Internal")] static extern void ff9_text_close();
    [DllImport("__Internal")] static extern int ff9_text_take(byte[] buf, int size);
    static int shownFor;
    static bool askAgain;
    static readonly byte[] reply = new byte[4096];
    [DllImport("__Internal")] static extern unsafe int ff9_touch_take(float* xyWhat, int max);      // GameActivity.touchGame
    [DllImport("__Internal")] static extern void ff9_gui_shown(int on);     // the on-screen pad's MODS button
    static bool shown;
    static readonly float[] touched = new float[64 * 3];

    static TextEditor? Editing() => Keyboard == 0 ? null : GUIUtility.QueryStateObject(typeof(TextEditor), Keyboard) as TextEditor;

    static void KeyboardTick() {
        if (Keyboard == 0 && shownFor == 0) return;
        var ed = Editing();
        int want = ed != null ? Keyboard : 0;
        if (want != shownFor || want != 0 && askAgain) {
            if (want != 0) ff9_text_open("\u0002" + ed!.content.text);       // (a leading \u0002: a mod's field)
            else ff9_text_close();
            shownFor = want;
        }
        askAgain = false;
        if (shownFor == 0) return;
        int n = ff9_text_take(reply, reply.Length);
        if (n < 0) return;
        string text = Encoding.UTF8.GetString(reply, 0, n);
        if (!text.StartsWith('\u0001')) return;     // OK in the box starts with it, Cancel doesn't (GameActivity)
        // as typed on a keyboard: select all, delete, the characters, Enter
        typed.Enqueue(new GuiEvent { Type = EventType.KeyDown, Key = KeyCode.A, Modifiers = EventModifiers.Control });
        typed.Enqueue(new GuiEvent { Type = EventType.KeyDown, Key = KeyCode.Backspace, Modifiers = EventModifiers.FunctionKey });
        foreach (char c in text.Skip(1)) typed.Enqueue(new GuiEvent { Type = EventType.KeyDown, Character = c });
        typed.Enqueue(new GuiEvent { Type = EventType.KeyDown, Key = KeyCode.Return, Character = '\n' });
    }

    // ---- events as a control sees them ----
    public static EventType TypeOf(GuiEvent e) => e == Current && Level > 0 && !Enabled && e.Type is not (EventType.Repaint or EventType.Layout or EventType.Used) ? EventType.Ignore : e.Type;

    public static EventType TypeFor(int id) {
        var t = TypeOf(Current);
        switch (t) {
            case EventType.MouseDown: case EventType.MouseUp: case EventType.MouseDrag: case EventType.MouseMove:
                if (Hot == 0) return Visible.Contains(ToLocal(Current.Mouse)) ? t : EventType.Ignore;
                return Hot == id ? t : EventType.Ignore;
            case EventType.KeyDown: case EventType.KeyUp: return Keyboard == id ? t : EventType.Ignore;
        }
        return t;
    }

    static bool Over(Rect r) { var m = ToLocal(Current.Mouse); return r.Contains(m) && Visible.Contains(m); }

    /// GUI.Button and GUI.Toggle, which the C# side leaves to the player. True when pressed and let go on it.
    public static bool Button(Rect r, GUIContent c, GuiStyleData s, int id, bool on) {
        switch (TypeFor(id)) {
            case EventType.MouseDown when Over(r): Hot = id; Current.Type = EventType.Used; break;
            case EventType.MouseDrag when Hot == id: Current.Type = EventType.Used; break;
            case EventType.MouseUp when Hot == id:
                bool hit = Over(r);
                Hot = 0; Current.Type = EventType.Used;
                if (hit) Changed = true;
                return hit;
            case EventType.Repaint: DrawFor(s, r, c, id, on); break;
        }
        return false;
    }
}
