// Papirco - instalacioni program (i program za uklanjanje, kad se prevede sa /define:UNINSTALLER).
// Izgled kao aplikacija: tamna pozadina (#121114), zlatna dugmad (#daa35c), Segoe UI, logo i ikonica Papirco-a.
// Prevodi ga installer\build-installer.ps1 kompajlerom koji je deo Windows-a (.NET Framework 4, csc.exe) - nista se ne
// preuzima. Pisano za C# 5 (taj kompajler ne zna noviju sintaksu).
//
// Instalacija (PapircoSetup.exe, nosi Papirco.zip kao resurs):
//   program  -> izabrani folder (podrazumevano %LOCALAPPDATA%\Programs\Papirco), za trenutnog korisnika, bez admin prava
//   podaci   -> %LOCALAPPDATA%\Papirco (pravi ih aplikacija; nova instalacija ih ne dira)
//   precice  -> meni Start (uvek) i radna povrsina (po izboru); unos u "Instalirane aplikacije"
//   /quiet   -> tiha instalacija bez prozora
// Uklanjanje (Uninstall.exe /uninstall u folderu programa): pita da li da obrise i nauceno (podrazumevano NE); /quiet bez prozora.
// made by: @seemovitch

using System;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Text;
using System.IO;
using System.IO.Compression;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Threading;
using System.Windows.Forms;
using Microsoft.Win32;

namespace PapircoSetup
{
    static class Theme
    {
        // razmera ekrana (125%, 150%...): pozicije i velicine se mnoze, a fontovi (u tackama) se skaliraju sami
        public static float F = 1f;

        public static int S(float v)
        {
            return (int)Math.Round(v * F);
        }

        public static readonly Color Back = Color.FromArgb(0x12, 0x11, 0x14);
        public static readonly Color Panel = Color.FromArgb(0x1b, 0x1a, 0x20);
        public static readonly Color Line = Color.FromArgb(0x2c, 0x2b, 0x31);
        public static readonly Color Gold = Color.FromArgb(0xda, 0xa3, 0x5c);
        public static readonly Color GoldHover = Color.FromArgb(0xe6, 0xb4, 0x73);
        public static readonly Color GoldText = Color.FromArgb(0x20, 0x14, 0x00);
        public static readonly Color Text = Color.FromArgb(0xf2, 0xf2, 0xf2);
        public static readonly Color Muted = Color.FromArgb(0x9a, 0x99, 0xa0);
        public static readonly Color Danger = Color.FromArgb(0xff, 0x87, 0x90);
        public static readonly Color DangerBack = Color.FromArgb(0x3a, 0x1f, 0x24);

        public static Font Font(float size, FontStyle style)
        {
            return new Font("Segoe UI", size, style, GraphicsUnit.Point);
        }

        public static GraphicsPath Round(RectangleF r, float radius)
        {
            float d = radius * 2;
            GraphicsPath p = new GraphicsPath();
            p.AddArc(r.X, r.Y, d, d, 180, 90);
            p.AddArc(r.Right - d, r.Y, d, d, 270, 90);
            p.AddArc(r.Right - d, r.Bottom - d, d, d, 0, 90);
            p.AddArc(r.X, r.Bottom - d, d, d, 90, 90);
            p.CloseFigure();
            return p;
        }
    }

    // Dugme kao u aplikaciji: zaobljeno, zlatno (glavna radnja), providno sa ivicom (sporedna) ili crvenkasto (brisanje)
    class PillButton : Control
    {
        public enum Kind { Primary, Ghost, Danger }

        public Kind Style = Kind.Primary;
        bool hover;
        bool down;

        public PillButton(string text, Kind style)
        {
            Text = text;
            Style = style;
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.UserPaint | ControlStyles.OptimizedDoubleBuffer
                     | ControlStyles.SupportsTransparentBackColor, true);
            BackColor = Color.Transparent;
            Font = Theme.Font(10.5f, FontStyle.Bold);
            Cursor = Cursors.Hand;
            Size = new Size(Theme.S(140), Theme.S(40));
        }

        protected override void OnMouseEnter(EventArgs e) { hover = true; Invalidate(); base.OnMouseEnter(e); }
        protected override void OnMouseLeave(EventArgs e) { hover = false; down = false; Invalidate(); base.OnMouseLeave(e); }
        protected override void OnMouseDown(MouseEventArgs e) { down = true; Invalidate(); base.OnMouseDown(e); }
        protected override void OnMouseUp(MouseEventArgs e) { down = false; Invalidate(); base.OnMouseUp(e); }
        protected override void OnEnabledChanged(EventArgs e) { Invalidate(); base.OnEnabledChanged(e); }

        protected override void OnPaint(PaintEventArgs e)
        {
            Graphics g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.TextRenderingHint = TextRenderingHint.ClearTypeGridFit;
            RectangleF r = new RectangleF(0.5f, 0.5f + (down ? 1 : 0), Width - 1, Height - 2);
            using (GraphicsPath p = Theme.Round(r, (Height - 2) / 2f))
            {
                Color fill;
                Color text;
                Color border = Color.Empty;
                if (Style == Kind.Primary)
                {
                    fill = !Enabled ? Color.FromArgb(0x5a, 0x4a, 0x35) : hover ? Theme.GoldHover : Theme.Gold;
                    text = Theme.GoldText;
                }
                else if (Style == Kind.Danger)
                {
                    fill = hover ? Color.FromArgb(0x4a, 0x26, 0x2c) : Theme.DangerBack;
                    text = Theme.Danger;
                    border = Color.FromArgb(0x6e, 0x33, 0x3a);
                }
                else
                {
                    fill = hover ? Color.FromArgb(0x26, 0x25, 0x2c) : Theme.Back;
                    text = Enabled ? Theme.Text : Theme.Muted;
                    border = Theme.Line;
                }
                using (SolidBrush b = new SolidBrush(fill)) { g.FillPath(b, p); }
                if (border != Color.Empty)
                {
                    using (Pen pen = new Pen(border)) { g.DrawPath(pen, p); }
                }
                TextRenderer.DrawText(g, Text, Font, Rectangle.Round(r), text,
                    TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter | TextFormatFlags.NoPadding);
            }
        }
    }

    // Kvadratic za izbor (zlatni kad je ukljucen) sa tekstom pored
    class CheckRow : Control
    {
        public bool Checked;

        public CheckRow(string text, bool on)
        {
            Text = text;
            Checked = on;
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.UserPaint | ControlStyles.OptimizedDoubleBuffer, true);
            BackColor = Theme.Back;
            Font = Theme.Font(10f, FontStyle.Regular);
            Cursor = Cursors.Hand;
            Height = Theme.S(26);
        }

        protected override void OnClick(EventArgs e) { Checked = !Checked; Invalidate(); base.OnClick(e); }

        protected override void OnPaint(PaintEventArgs e)
        {
            Graphics g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.Clear(BackColor);
            float k = Theme.F;
            RectangleF box = new RectangleF(1, 4 * k, 17 * k, 17 * k);
            using (GraphicsPath p = Theme.Round(box, 4 * k))
            {
                if (Checked)
                {
                    using (SolidBrush b = new SolidBrush(Theme.Gold)) { g.FillPath(b, p); }
                    using (Pen pen = new Pen(Theme.GoldText, 2f * k))
                    {
                        pen.StartCap = LineCap.Round;
                        pen.EndCap = LineCap.Round;
                        g.DrawLines(pen, new PointF[] { new PointF(5 * k, 12.5f * k), new PointF(8.5f * k, 16 * k), new PointF(14.5f * k, 8.5f * k) });
                    }
                }
                else
                {
                    using (Pen pen = new Pen(Color.FromArgb(0x55, 0x54, 0x5c), 1.4f)) { g.DrawPath(pen, p); }
                }
            }
            TextRenderer.DrawText(g, Text, Font, new Point(Theme.S(28), Theme.S(4)), Theme.Text, TextFormatFlags.NoPadding);
        }
    }

    // Traka napretka: tamna staza, zlatno punjenje
    class GoldProgress : Control
    {
        double value;

        public GoldProgress()
        {
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.UserPaint | ControlStyles.OptimizedDoubleBuffer, true);
            BackColor = Theme.Back;
            Height = Theme.S(10);
        }

        public double Value
        {
            get { return value; }
            set { this.value = Math.Max(0, Math.Min(1, value)); Invalidate(); }
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            Graphics g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.Clear(BackColor);
            RectangleF track = new RectangleF(0, 0, Width - 1, Height - 1);
            using (GraphicsPath p = Theme.Round(track, (Height - 1) / 2f))
            using (SolidBrush b = new SolidBrush(Theme.Panel))
            {
                g.FillPath(b, p);
            }
            float w = (float)((Width - 1) * value);
            if (w >= Height)
            {
                using (GraphicsPath p = Theme.Round(new RectangleF(0, 0, w, Height - 1), (Height - 1) / 2f))
                using (SolidBrush b = new SolidBrush(Theme.Gold))
                {
                    g.FillPath(b, p);
                }
            }
        }
    }

    class SetupForm : Form
    {
        const string AppName = "Papirco";
        const string UninstallKey = @"Software\Microsoft\Windows\CurrentVersion\Uninstall\Papirco";

        // logicka velicina stranice (pre skaliranja za ekran)
        const int PW = 560;
        const int PH = 260;

        readonly bool uninstaller;
        readonly string version;
        readonly Image logo;
        readonly Image icon;
        readonly Panel page = new Panel();
        string installDir;
        bool desktopShortcut = true;
        bool launchAfter = true;
        bool working;
        Point dragFrom;

        [DllImport("gdi32.dll")]
        static extern IntPtr CreateRoundRectRgn(int l, int t, int r, int b, int w, int h);

        [DllImport("user32.dll")]
        static extern bool SetProcessDPIAware();

        public SetupForm(bool uninstaller, string dirArg)
        {
            this.uninstaller = uninstaller;
            version = ReadText("version.txt", "3.0");
            logo = ReadImage("logo.png");
            icon = ReadImage("icon.png");
            installDir = dirArg ?? DefaultDir(uninstaller);

            Text = uninstaller ? "Ukloni Papirco" : "Papirco " + version + " - instalacija";
            FormBorderStyle = FormBorderStyle.None;
            StartPosition = FormStartPosition.CenterScreen;
            ClientSize = new Size(Theme.S(640), Theme.S(430));
            BackColor = Theme.Back;
            ForeColor = Theme.Text;
            Font = Theme.Font(10f, FontStyle.Regular);
            DoubleBuffered = true;
            try { Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath); } catch (Exception) { }
            Region = Region.FromHrgn(CreateRoundRectRgn(0, 0, ClientSize.Width + 1, ClientSize.Height + 1, Theme.S(22), Theme.S(22)));

            Place(page, 40, 150, 560, 260);
            page.BackColor = Theme.Back;
            Controls.Add(page);

            PillButton close = new PillButton("✕", PillButton.Kind.Ghost);
            close.Font = Theme.Font(9f, FontStyle.Regular);
            Place(close, 640 - 46, 14, 32, 32);
            close.Click += delegate { if (!working) { Close(); } };
            Controls.Add(close);

            MouseDown += delegate(object s, MouseEventArgs e) { dragFrom = e.Location; };
            MouseMove += delegate(object s, MouseEventArgs e)
            {
                if (e.Button == MouseButtons.Left)
                {
                    Location = new Point(Location.X + e.X - dragFrom.X, Location.Y + e.Y - dragFrom.Y);
                }
            };

            if (uninstaller) { ShowUninstallConfirm(); } else { ShowWelcome(); }
        }

        // senka oko prozora bez okvira
        protected override CreateParams CreateParams
        {
            get
            {
                CreateParams cp = base.CreateParams;
                cp.ClassStyle |= 0x20000;
                return cp;
            }
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            Graphics g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.InterpolationMode = InterpolationMode.HighQualityBicubic;
            // zaglavlje: ikonica, logo i podnaslov; tanka linija ispod
            if (icon != null) { g.DrawImage(icon, Theme.S(40), Theme.S(38), Theme.S(64), Theme.S(64)); }
            if (logo != null) { g.DrawImage(logo, Theme.S(118), Theme.S(40), Theme.S(165), Theme.S(48)); }
            TextRenderer.DrawText(g, uninstaller ? "Uklanjanje programa" : "AI asistent za dokumente  ·  verzija " + version,
                Theme.Font(10f, FontStyle.Regular), new Point(Theme.S(122), Theme.S(88)), Theme.Muted, TextFormatFlags.NoPadding);
            using (Pen p = new Pen(Theme.Line)) { g.DrawLine(p, Theme.S(40), Theme.S(126), ClientSize.Width - Theme.S(40), Theme.S(126)); }
            using (Pen p = new Pen(Color.FromArgb(0x26, 0x25, 0x2b)))
            using (GraphicsPath border = Theme.Round(new RectangleF(0.5f, 0.5f, ClientSize.Width - 1.5f, ClientSize.Height - 1.5f), Theme.S(11)))
            {
                g.DrawPath(p, border);
            }
        }

        // ---- stranice ----

        static void Place(Control c, int x, int y, int w, int h)
        {
            c.SetBounds(Theme.S(x), Theme.S(y), Theme.S(w), Theme.S(h));
        }

        Label AddLabel(string text, int y, float size, FontStyle style, Color color, int height)
        {
            Label l = new Label();
            l.Text = text;
            l.Font = Theme.Font(size, style);
            l.ForeColor = color;
            l.BackColor = Theme.Back;
            Place(l, 0, y, PW, height);
            page.Controls.Add(l);
            return l;
        }

        PillButton AddButton(string text, PillButton.Kind kind, int x, int width, EventHandler click)
        {
            PillButton b = new PillButton(text, kind);
            Place(b, x, PH - 44, width, 40);
            b.Click += click;
            page.Controls.Add(b);
            return b;
        }

        void Clear()
        {
            page.Controls.Clear();
        }

        void ShowWelcome()
        {
            Clear();
            AddLabel("Dobro došao u Papirco", 0, 15f, FontStyle.Bold, Theme.Text, 32);
            AddLabel("Pitanja o tabelama, popunjavanje obrazaca, sažeci dokumenata - sve radi na ovom računaru, "
                     + "bez interneta. Modeli Hugo mini, Zorka 3.0 i Zorka MEGA se preuzimaju iz aplikacije kad ih izabereš.",
                36, 10f, FontStyle.Regular, Theme.Muted, 62);

            AddLabel("Instaliraj u", 106, 9f, FontStyle.Bold, Theme.Muted, 18);
            Label path = AddLabel(installDir, 126, 10f, FontStyle.Regular, Theme.Text, 22);
            path.AutoEllipsis = true;
            path.Width = Theme.S(PW - 120);
            PillButton change = new PillButton("Promeni…", PillButton.Kind.Ghost);
            change.Font = Theme.Font(9.5f, FontStyle.Regular);
            Place(change, PW - 108, 120, 108, 32);
            change.Click += delegate
            {
                using (FolderBrowserDialog d = new FolderBrowserDialog())
                {
                    d.Description = "Izaberi folder za Papirco";
                    d.SelectedPath = Directory.Exists(installDir) ? installDir : Path.GetDirectoryName(installDir);
                    if (d.ShowDialog(this) == DialogResult.OK)
                    {
                        installDir = d.SelectedPath.EndsWith(AppName, StringComparison.OrdinalIgnoreCase)
                            ? d.SelectedPath : Path.Combine(d.SelectedPath, AppName);
                        path.Text = installDir;
                    }
                }
            };
            page.Controls.Add(change);

            CheckRow desk = new CheckRow("Prečica na radnoj površini", desktopShortcut);
            Place(desk, 0, 160, 300, 26);
            desk.Click += delegate { desktopShortcut = desk.Checked; };
            page.Controls.Add(desk);
            CheckRow launch = new CheckRow("Pokreni Papirco posle instalacije", launchAfter);
            Place(launch, 0, 186, 320, 26);
            launch.Click += delegate { launchAfter = launch.Checked; };
            page.Controls.Add(launch);

            AddButton("Otkaži", PillButton.Kind.Ghost, PW - 290, 120, delegate { Close(); });
            AddButton("Instaliraj", PillButton.Kind.Primary, PW - 160, 160, delegate { StartWork(); });
        }

        void ShowProgress(string title, out Label status, out GoldProgress bar)
        {
            Clear();
            AddLabel(title, 10, 15f, FontStyle.Bold, Theme.Text, 32);
            status = AddLabel("Pripremam…", 60, 10f, FontStyle.Regular, Theme.Muted, 22);
            bar = new GoldProgress();
            Place(bar, 0, 96, PW, 10);
            page.Controls.Add(bar);
        }

        void ShowDone(string title, string text, bool offerLaunch)
        {
            Clear();
            AddLabel("✓  " + title, 10, 15f, FontStyle.Bold, Theme.Gold, 32);
            AddLabel(text, 52, 10f, FontStyle.Regular, Theme.Muted, 80);
            string exe = Path.Combine(installDir, "Papirco.exe");
            AddButton(offerLaunch && launchAfter ? "Pokreni Papirco" : "Završi", PillButton.Kind.Primary, PW - 180, 180, delegate
            {
                if (offerLaunch && launchAfter && File.Exists(exe))
                {
                    try { Process.Start(new ProcessStartInfo(exe) { WorkingDirectory = installDir }); } catch (Exception) { }
                }
                Close();
            });
        }

        void ShowError(string message)
        {
            Clear();
            AddLabel("Nije uspelo", 10, 15f, FontStyle.Bold, Theme.Danger, 32);
            AddLabel(message, 52, 10f, FontStyle.Regular, Theme.Muted, 120);
            AddButton("Zatvori", PillButton.Kind.Ghost, PW - 140, 140, delegate { Close(); });
        }

        void ShowUninstallConfirm()
        {
            Clear();
            AddLabel("Ukloniti Papirco sa ovog računara?", 0, 15f, FontStyle.Bold, Theme.Text, 32);
            AddLabel("Program iz foldera " + installDir + " i prečice biće uklonjeni.", 40, 10f, FontStyle.Regular, Theme.Muted, 40);
            CheckRow data = new CheckRow("Obriši i ono što je Zorka naučila, podešavanja, istoriju, šablone i preuzete modele", false);
            Place(data, 0, 96, PW, 26);
            page.Controls.Add(data);
            AddLabel("Ako ostane neoznačeno, sve to ostaje za ponovnu instalaciju (" + DataDir() + ").", 124, 9f,
                FontStyle.Regular, Theme.Muted, 36);
            AddButton("Otkaži", PillButton.Kind.Ghost, PW - 290, 120, delegate { Close(); });
            AddButton("Ukloni", PillButton.Kind.Danger, PW - 160, 160, delegate { StartUninstall(data.Checked); });
        }

        // ---- instalacija ----

        void StartWork()
        {
            working = true;
            Label status;
            GoldProgress bar;
            ShowProgress("Instaliram Papirco…", out status, out bar);
            Thread t = new Thread(delegate()
            {
                try
                {
                    Install(installDir, desktopShortcut, delegate(string s, double v)
                    {
                        BeginInvoke((MethodInvoker)delegate { status.Text = s; bar.Value = v; });
                    });
                    BeginInvoke((MethodInvoker)delegate
                    {
                        working = false;
                        ShowDone("Papirco je instaliran", "Prečice su u meniju Start" + (desktopShortcut ? " i na radnoj površini" : "")
                            + ". Modeli Hugo mini, Zorka 3.0 i Zorka MEGA se preuzimaju iz aplikacije (meni modela, dole levo). "
                            + "Ukloniti ga možeš iz Podešavanja Windows-a → Aplikacije.", true);
                    });
                }
                catch (Exception e)
                {
                    BeginInvoke((MethodInvoker)delegate { working = false; ShowError(e.Message); });
                }
            });
            t.IsBackground = true;
            t.Start();
        }

        public delegate void Report(string status, double progress);

        public static void Install(string dir, bool desktop, Report report)
        {
            report("Zatvaram staru verziju ako je pokrenuta…", 0.02);
            StopRunning(dir);
            if (Directory.Exists(dir))
            {
                report("Uklanjam staru verziju programa (podaci ostaju)…", 0.04);
                Directory.Delete(dir, true);
            }
            Directory.CreateDirectory(dir);

            // Papirco.zip iz resursa -> privremeni fajl -> raspakivanje uz napredak po bajtovima
            string zipPath = Path.Combine(Path.GetTempPath(), "papirco-setup-" + Process.GetCurrentProcess().Id + ".zip");
            try
            {
                using (Stream res = Assembly.GetExecutingAssembly().GetManifestResourceStream("Papirco.zip"))
                {
                    if (res == null) { throw new InvalidOperationException("instalacija je oštećena (nema Papirco.zip)"); }
                    using (FileStream f = File.Create(zipPath)) { res.CopyTo(f); }
                }
                using (ZipArchive zip = ZipFile.OpenRead(zipPath))
                {
                    long total = 0;
                    foreach (ZipArchiveEntry e in zip.Entries) { total += e.Length; }
                    long done = 0;
                    string root = Path.GetFullPath(dir + Path.DirectorySeparatorChar);
                    foreach (ZipArchiveEntry e in zip.Entries)
                    {
                        string target = Path.GetFullPath(Path.Combine(dir, e.FullName));
                        if (!target.StartsWith(root, StringComparison.OrdinalIgnoreCase))
                        {
                            throw new InvalidOperationException("neispravna putanja u paketu: " + e.FullName);
                        }
                        if (e.FullName.EndsWith("/"))
                        {
                            Directory.CreateDirectory(target);
                            continue;
                        }
                        Directory.CreateDirectory(Path.GetDirectoryName(target));
                        e.ExtractToFile(target, true);
                        done += e.Length;
                        report("Raspakujem…  " + (int)(100.0 * done / Math.Max(1, total)) + "%", 0.05 + 0.85 * done / Math.Max(1, total));
                    }
                }
            }
            finally
            {
                try { File.Delete(zipPath); } catch (Exception) { }
            }

            report("Pravim prečice i unos u Instalirane aplikacije…", 0.93);
            string uninstall = Path.Combine(dir, "Uninstall.exe");
            // program za uklanjanje je ISTI fajl kao ovaj instaler (pokrece se sa /uninstall): Windows (Smart App Control,
            // SmartScreen) ga onda tretira isto kao instaler koji je vec smeo da se pokrene - zaseban nepotpisan Uninstall.exe
            // je Smart App Control blokirao (izmereno na ovom racunaru), pa Papirco ne bi mogao da se ukloni
            File.Copy(Application.ExecutablePath, uninstall, true);
            string exe = Path.Combine(dir, "Papirco.exe");
            Shortcut(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Programs), "Papirco.lnk"), exe, dir);
            string deskLink = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory), "Papirco.lnk");
            if (desktop) { Shortcut(deskLink, exe, dir); } else if (File.Exists(deskLink)) { File.Delete(deskLink); }

            using (RegistryKey k = Registry.CurrentUser.CreateSubKey(UninstallKey))
            {
                k.SetValue("DisplayName", "Papirco");
                k.SetValue("DisplayVersion", ReadText("version.txt", "3.0"));
                k.SetValue("Publisher", "seemovitch");
                k.SetValue("DisplayIcon", exe + ",0");
                k.SetValue("InstallLocation", dir);
                k.SetValue("UninstallString", "\"" + uninstall + "\" /uninstall");
                k.SetValue("QuietUninstallString", "\"" + uninstall + "\" /uninstall /quiet");
                k.SetValue("InstallDate", DateTime.Now.ToString("yyyyMMdd"));
                k.SetValue("EstimatedSize", (int)(DirSize(dir) / 1024), RegistryValueKind.DWord);
                k.SetValue("NoModify", 1, RegistryValueKind.DWord);
                k.SetValue("NoRepair", 1, RegistryValueKind.DWord);
            }
            report("Gotovo", 1.0);
        }

        // ---- uklanjanje ----

        void StartUninstall(bool deleteData)
        {
            working = true;
            Label status;
            GoldProgress bar;
            ShowProgress("Uklanjam Papirco…", out status, out bar);
            Thread t = new Thread(delegate()
            {
                try
                {
                    Uninstall(installDir, deleteData, delegate(string s, double v)
                    {
                        BeginInvoke((MethodInvoker)delegate { status.Text = s; bar.Value = v; });
                    });
                    BeginInvoke((MethodInvoker)delegate
                    {
                        working = false;
                        ShowDone("Papirco je uklonjen", deleteData ? "Uklonjeni su i naučeno, podešavanja i preuzeti modeli."
                            : "Ono što je Zorka naučila i preuzeti modeli su sačuvani u " + DataDir() + ".", false);
                    });
                }
                catch (Exception e)
                {
                    BeginInvoke((MethodInvoker)delegate { working = false; ShowError(e.Message); });
                }
            });
            t.IsBackground = true;
            t.Start();
        }

        public static void Uninstall(string dir, bool deleteData, Report report)
        {
            report("Zatvaram Papirco ako je pokrenut…", 0.1);
            StopRunning(dir);
            report("Uklanjam prečice i unos u Instalirane aplikacije…", 0.3);
            TryDelete(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Programs), "Papirco.lnk"));
            TryDelete(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory), "Papirco.lnk"));
            try { Registry.CurrentUser.DeleteSubKeyTree(UninstallKey, false); } catch (Exception) { }
            if (deleteData && Directory.Exists(DataDir()))
            {
                report("Brišem naučeno, podešavanja i preuzete modele…", 0.5);
                Directory.Delete(DataDir(), true);
            }
            report("Uklanjam program…", 0.7);
            string self = Path.GetFullPath(Application.ExecutablePath);
            foreach (string f in Directory.GetFiles(dir, "*", SearchOption.AllDirectories))
            {
                if (!string.Equals(Path.GetFullPath(f), self, StringComparison.OrdinalIgnoreCase)) { TryDelete(f); }
            }
            pendingCleanup = dir; // ovaj program i folder se brisu POSLE izlaska (vidi Main)
            report("Gotovo", 1.0);
        }

        // ---- pomocno ----

        static string DataDir()
        {
            return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Papirco");
        }

        static void StopRunning(string dir)
        {
            foreach (Process p in Process.GetProcessesByName(AppName))
            {
                try
                {
                    if (p.MainModule.FileName.StartsWith(dir, StringComparison.OrdinalIgnoreCase))
                    {
                        p.Kill();
                        p.WaitForExit(5000);
                    }
                }
                catch (Exception) { }
            }
        }

        static void TryDelete(string f)
        {
            try { if (File.Exists(f)) { File.Delete(f); } } catch (Exception) { }
        }

        static long DirSize(string dir)
        {
            long s = 0;
            foreach (string f in Directory.GetFiles(dir, "*", SearchOption.AllDirectories)) { s += new FileInfo(f).Length; }
            return s;
        }

        // precica preko WScript.Shell (COM, deo Windows-a)
        static void Shortcut(string link, string target, string workDir)
        {
            Type t = Type.GetTypeFromProgID("WScript.Shell");
            object shell = Activator.CreateInstance(t);
            object lnk = t.InvokeMember("CreateShortcut", BindingFlags.InvokeMethod, null, shell, new object[] { link });
            Type lt = lnk.GetType();
            lt.InvokeMember("TargetPath", BindingFlags.SetProperty, null, lnk, new object[] { target });
            lt.InvokeMember("WorkingDirectory", BindingFlags.SetProperty, null, lnk, new object[] { workDir });
            lt.InvokeMember("IconLocation", BindingFlags.SetProperty, null, lnk, new object[] { target + ",0" });
            lt.InvokeMember("Description", BindingFlags.SetProperty, null, lnk, new object[] { "Papirco - AI asistent za dokumente" });
            lt.InvokeMember("Save", BindingFlags.InvokeMethod, null, lnk, null);
            Marshal.ReleaseComObject(lnk);
            Marshal.ReleaseComObject(shell);
        }

        static string ReadText(string name, string fallback)
        {
            using (Stream s = Assembly.GetExecutingAssembly().GetManifestResourceStream(name))
            {
                if (s == null) { return fallback; }
                using (StreamReader r = new StreamReader(s)) { return r.ReadToEnd().Trim(); }
            }
        }

        static Image ReadImage(string name)
        {
            Stream s = Assembly.GetExecutingAssembly().GetManifestResourceStream(name);
            return s == null ? null : Image.FromStream(s);
        }

        static void Fail(Exception e)
        {
            string text = e == null ? "nepoznata greška" : e.ToString();
            try { File.AppendAllText(Path.Combine(Path.GetTempPath(), "papirco-setup.log"), DateTime.Now + "  " + text + Environment.NewLine); }
            catch (Exception) { }
            MessageBox.Show("Došlo je do greške:\n\n" + (e == null ? text : e.Message) + "\n\nDetalji su u %TEMP%\\papirco-setup.log",
                "Papirco", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }

        static string DefaultDir(bool uninstaller)
        {
            return uninstaller ? AppDomain.CurrentDomain.BaseDirectory.TrimEnd('\\')
                : Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), @"Programs\Papirco");
        }

        // /quiet - bez prozora; /dir:<folder> - folder programa (podrazumevano %LOCALAPPDATA%\Programs\Papirco)
        [STAThread]
        static int Main(string[] args)
        {
            bool quiet = Array.Exists(args, delegate(string a) { return a.Equals("/quiet", StringComparison.OrdinalIgnoreCase); });
            string dirArg = null;
            foreach (string a in args)
            {
                if (a.StartsWith("/dir:", StringComparison.OrdinalIgnoreCase)) { dirArg = Path.GetFullPath(a.Substring(5).Trim('"')); }
            }
            bool uninstall = Array.Exists(args, delegate(string a) { return a.Equals("/uninstall", StringComparison.OrdinalIgnoreCase); });
            if (quiet)
            {
                try
                {
                    string dir = dirArg ?? DefaultDir(uninstall);
                    if (uninstall) { Uninstall(dir, false, delegate { }); } else { Install(dir, true, delegate { }); }
                    RunPendingCleanup();
                    return 0;
                }
                catch (Exception e)
                {
                    Console.Error.WriteLine(e.Message);
                    return 1;
                }
            }
            // neocekivana greska ne sme da zatvori prozor bez reci - ide u %TEMP%\papirco-setup.log i u poruku
            Application.ThreadException += delegate(object s, ThreadExceptionEventArgs e) { Fail(e.Exception); };
            AppDomain.CurrentDomain.UnhandledException += delegate(object s, UnhandledExceptionEventArgs e)
            {
                Fail(e.ExceptionObject as Exception);
            };
            try
            {
                SetProcessDPIAware();
                using (Graphics g = Graphics.FromHwnd(IntPtr.Zero)) { Theme.F = g.DpiX / 96f; }
            }
            catch (Exception) { }
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            Application.Run(new SetupForm(uninstall, dirArg));
            RunPendingCleanup();
            return 0;
        }

        // folder koji treba obrisati kad se ovaj program zatvori (posle uklanjanja - u njemu je i ovaj Uninstall.exe)
        static volatile string pendingCleanup;

        // Posle izlaska: sacekaj ~2 s (ping radi i bez konzole; "timeout" bez konzole odmah pada, pa bi se folder brisao
        // dok ovaj program jos radi) pa obrisi folder sa ovim programom
        static void RunPendingCleanup()
        {
            string dir = pendingCleanup;
            if (dir == null)
            {
                return;
            }
            ProcessStartInfo cleanup = new ProcessStartInfo("cmd.exe",
                "/c ping -n 3 127.0.0.1 >nul & rmdir /s /q \"" + dir + "\"");
            cleanup.CreateNoWindow = true;
            cleanup.UseShellExecute = false;
            cleanup.WorkingDirectory = Path.GetTempPath();
            Process.Start(cleanup);
        }
    }
}
