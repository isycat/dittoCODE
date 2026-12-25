using System; using System.Collections.Generic; using System.Diagnostics; using System.Drawing; using System.Drawing.Imaging; using System.IO; using System.Runtime.InteropServices; using System.Text; using System.Threading;
public static class Typing {
  [DllImport("user32.dll")] static extern IntPtr GetDC(IntPtr h);
  [DllImport("user32.dll")] static extern int ReleaseDC(IntPtr h, IntPtr dc);
  [DllImport("gdi32.dll")] static extern bool BitBlt(IntPtr d, int x, int y, int w, int h, IntPtr s, int sx, int sy, int rop);
  [DllImport("user32.dll")] static extern bool PostMessage(IntPtr h, uint m, IntPtr w, IntPtr l);
  [DllImport("user32.dll")] static extern uint MapVirtualKey(uint c, uint t);
  static int[] Snap(IntPtr h, Rectangle r) { using (var b = new Bitmap(r.Width, r.Height, PixelFormat.Format32bppRgb)) { using (var g = Graphics.FromImage(b)) { var d = g.GetHdc(); var s = GetDC(h); BitBlt(d, 0, 0, r.Width, r.Height, s, r.X, r.Y, 0x00CC0020); ReleaseDC(h, s); g.ReleaseHdc(d); }
    var l = b.LockBits(new Rectangle(0, 0, b.Width, b.Height), ImageLockMode.ReadOnly, PixelFormat.Format32bppRgb); var a = new int[b.Width * b.Height]; Marshal.Copy(l.Scan0, a, 0, a.Length); b.UnlockBits(l); return a; } }
  static void Save(int[] a, Rectangle r, string f) { using (var b = new Bitmap(r.Width, r.Height, PixelFormat.Format32bppRgb)) { var l = b.LockBits(new Rectangle(0, 0, b.Width, b.Height), ImageLockMode.WriteOnly, PixelFormat.Format32bppRgb); Marshal.Copy(a, 0, l.Scan0, a.Length); b.UnlockBits(l); b.Save(f); } }
  static int Diff(int[] a, int[] b) { int n = 0; for (int i = 0; i < a.Length; i++) if ((a[i] & 0xFFFFFF) != (b[i] & 0xFFFFFF)) n++; return n; }
  static void Post(bool letter) { if (letter) PostMessage(Win.H, 0x102, (IntPtr)'x', (IntPtr)1); else { long l = 1 | ((long)MapVirtualKey(8, 0) << 16); PostMessage(Win.H, 0x100, (IntPtr)8, (IntPtr)l); PostMessage(Win.H, 0x101, (IntPtr)8, (IntPtr)(l | 0xC0000000L)); } }
  static double Median(List<double> v) { var s = new List<double>(v); s.Sort(); return (s[(s.Count - 1) / 2] + s[s.Count / 2]) / 2; }
  static string Say(string n, List<double> v) { var s = new List<double>(v); s.Sort(); return n + ": median " + Median(v).ToString("0") + " ms, slowest " + s[s.Count - 1].ToString("0") + " ms, keys " + v.Count; }
  public static string Probe(Rectangle r, string file) { var a = Snap(Win.H, r); Save(a, r, file); var c = new HashSet<int>(a); return "snap colours " + c.Count; }
  // [n] letters typed and deleted; milliseconds from the post to the first change of [left] and, where given, [right].
  public static string Time(int n, Rectangle left, Rectangle right) {
    bool two = right.Width > 0; var L = new List<double>(); var R = new List<double>(); var E = new List<double>(); int missed = 0;
    for (int k = 0; k < n * 2; k++) {
      var l0 = Snap(Win.H, left); var r0 = two ? Snap(Win.H, right) : null; double lt = -1, rt = -1; var w = Stopwatch.StartNew(); Post(k % 2 == 0);
      while (w.ElapsedMilliseconds < 4000 && (lt < 0 || (two && rt < 0))) { if (lt < 0 && Diff(l0, Snap(Win.H, left)) > 0) lt = w.Elapsed.TotalMilliseconds; if (two && rt < 0 && Diff(r0, Snap(Win.H, right)) > 0) rt = w.Elapsed.TotalMilliseconds; }
      if (lt < 0 || (two && rt < 0)) { missed++; } if (lt >= 0) L.Add(lt); if (rt >= 0) R.Add(rt); if (two && (lt >= 0 || rt >= 0)) E.Add(lt < 0 ? rt : rt < 0 ? lt : Math.Min(lt, rt));
      Thread.Sleep(500);
    }
    if (L.Count == 0) return "no change seen"; var s = Say(two ? "source side" : "text", L); if (two) s += "\n" + Say("first of either", E) + "\n" + Say("preview side", R); return s + "\nmissed " + missed + "\nall " + string.Join(" ", L.ConvertAll(x => x.ToString("0"))) + (two ? "\npreview all " + string.Join(" ", R.ConvertAll(x => x.ToString("0"))) : "");
  }
  // Pictures of [r] for 600 ms after each of [n]*2 keys, each compared with the settled pictures of the text with and without the letter.
  public static string Pictures(int n, Rectangle r, string dir) {
    Directory.CreateDirectory(dir); Post(true); Thread.Sleep(1500); Post(false); Thread.Sleep(2000); var without = Snap(Win.H, r); Post(true); Thread.Sleep(2000); var with = Snap(Win.H, r); Post(false); Thread.Sleep(2000); int back = Diff(without, Snap(Win.H, r));
    Save(without, r, dir + "\\settled-without.png"); Save(with, r, dir + "\\settled-with.png"); int total = 0, before = 0, after = 0, other = 0; var lines = new StringBuilder(); double longest = 0;
    for (int k = 0; k < n * 2; k++) { bool letter = k % 2 == 0; var from = letter ? without : with; var to = letter ? with : without; var w = Stopwatch.StartNew(); Post(letter); double first = -1, lastBad = -1; int bad = 0;
      while (w.ElapsedMilliseconds < 700) { var s = Snap(Win.H, r); double t = w.Elapsed.TotalMilliseconds; total++; int a = Diff(s, to), b = Diff(s, from); if (a == 0) after++; else if (b == 0) before++; else { other++; bad++; if (first < 0) first = t; lastBad = t; if (bad <= 2 && other < 40) Save(s, r, dir + "\\key" + k + "-" + (letter ? "typed" : "deleted") + "-" + t.ToString("0") + "ms-" + Math.Min(a, b) + "px.png"); } Thread.Sleep(1); }
      if (bad > 0) { longest = Math.Max(longest, lastBad - first); lines.Append("\nkey " + k + (letter ? " typed" : " deleted") + ": " + bad + " wrong pictures from " + first.ToString("0") + " to " + lastBad.ToString("0") + " ms"); } Thread.Sleep(600); }
    return "pictures " + total + ": old text " + before + ", new text " + after + ", neither " + other + " (longest " + longest.ToString("0") + " ms); settled with/without differ by " + Diff(with, without) + ", back to start " + back + lines;
  }
}

