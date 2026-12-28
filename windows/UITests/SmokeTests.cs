using System.Diagnostics;
using FlaUI.Core.AutomationElements;
using FlaUI.Core.Capturing;
using FlaUI.Core.Definitions;
using FlaUI.Core.Input;
using FlaUI.Core.Tools;
using FlaUI.Core.WindowsAPI;
using FlaUI.UIA3;
using Xunit;

namespace Comicly.UITests;

public sealed class SmokeTests
{
    private static readonly TimeSpan Timeout = TimeSpan.FromSeconds(20);
    private static readonly string ShotDir = Path.Combine(AppContext.BaseDirectory, "screenshots");

    /// <summary>Gate for CI: the app starts, shows its window, opens Settings and comes back.</summary>
    [Fact]
    public void App_launches_and_navigates_to_settings_and_back()
    {
        var exe = Environment.GetEnvironmentVariable("COMICLY_EXE");
        if (string.IsNullOrEmpty(exe) || !File.Exists(exe))
        {
            Assert.Skip("Set COMICLY_EXE to a published Comicly.exe to run the UI smoke test.");
        }
        var dataDir = Path.Combine(Path.GetTempPath(), "comicly-smoke-" + Guid.NewGuid().ToString("N"));
        var psi = new ProcessStartInfo(exe!) { UseShellExecute = false, WorkingDirectory = Path.GetDirectoryName(exe)! };
        psi.Environment["COMICLY_DATA_DIR"] = dataDir;
        psi.Environment["COMICLY_DEMO_SOURCES"] = "1";
        using var process = Process.Start(psi)!;
        using var automation = new UIA3Automation();
        try
        {
            var window = WaitForWindow(process, automation, dataDir);
            Assert.Equal("Comicly", window.Title);
            PassOnboarding(window);
            Find(window, "LibraryEmptyState");

            Activate(Find(window, "Nav_settings"));
            Find(window, "Settings_appearance");
            AssertSelected(window, "Nav_settings");

            Activate(Find(window, "Nav_history"));
            Find(window, "HistoryEmptyState");
            AssertSelected(window, "Nav_history"); // W3: the item shown gets the selection, not the previous one

            Activate(Find(window, "Nav_library"));
            Find(window, "LibraryEmptyState");
            Assert.False(process.HasExited);
        }
        finally
        {
            try { if (!process.HasExited) { process.Kill(); } } catch (Exception) { }
            try { Directory.Delete(dataDir, true); } catch (Exception) { }
        }
    }

    /// <summary>
    /// Screenshot tour for mockup review (L12, T1, T2, T3, T12 in dark / light / true black,
    /// desktop and compact). Runs only when COMICLY_UI_TOUR=1; not a CI gate.
    /// </summary>
    [Fact]
    public void Screenshot_tour()
    {
        if (Environment.GetEnvironmentVariable("COMICLY_UI_TOUR") != "1")
        {
            Assert.Skip("Set COMICLY_UI_TOUR=1 to run the screenshot tour.");
        }
        var exe = Environment.GetEnvironmentVariable("COMICLY_EXE");
        if (string.IsNullOrEmpty(exe) || !File.Exists(exe))
        {
            Assert.Skip("Set COMICLY_EXE to a published Comicly.exe to run the UI smoke test.");
        }
        Directory.CreateDirectory(ShotDir);
        // CI keeps the data dir (COMICLY_UI_DATA) so the workflow can print crash.log.
        var dataDir = Environment.GetEnvironmentVariable("COMICLY_UI_DATA") is { Length: > 0 } d
            ? d
            : Path.Combine(Path.GetTempPath(), "comicly-ui-" + Guid.NewGuid().ToString("N"));
        if (Directory.Exists(dataDir))
        {
            Directory.Delete(dataDir, true);
        }

        var psi = new ProcessStartInfo(exe!) { UseShellExecute = false, WorkingDirectory = Path.GetDirectoryName(exe)! };
        psi.Environment["COMICLY_DATA_DIR"] = dataDir;
        psi.Environment["COMICLY_DEMO_SOURCES"] = "1";
        using var process = Process.Start(psi)!;
        using var automation = new UIA3Automation();
        try
        {
            var window = WaitForWindow(process, automation, dataDir);
            Assert.Equal("Comicly", window.Title);
            Resize(window, 1440, 900);

            // O1 → O2 → O4 → O6 → Library.
            Find(window, "OnboardingPrimary");
            Shot(window, "O1-desktop");
            Activate(Find(window, "OnboardingPrimary"));
            Find(window, "OnboardingConnectTracker");
            Shot(window, "O2-desktop");
            Activate(Find(window, "OnboardingSkip"));
            Find(window, "OnboardingAddList");
            Shot(window, "O4-desktop");
            Activate(Find(window, "OnboardingSkip"));
            Find(window, "OnboardingUpscaleDevice");
            Shot(window, "O6-desktop");
            Activate(Find(window, "OnboardingPrimary"));

            // L12: empty library with "All" + six tracker folders under Library.
            Find(window, "LibraryEmptyState");
            Find(window, "Folder_all");
            Shot(window, "L12-dark-desktop");

            // Every destination opens and shows its page.
            foreach (var (tag, expect) in new[]
            {
                ("updates", "UpdatesEmptyState"),
                ("downloads", "DownloadsEmptyState"),
                ("browse", "OpenSourceLists"),
                ("history", "HistoryEmptyState"),
                ("search", "SearchEmptyState"),
                ("settings", "Settings_appearance"),
                ("library", "LibraryEmptyState"),
            })
            {
                Activate(Find(window, "Nav_" + tag));
                Find(window, expect);
                AssertSelected(window, "Nav_" + tag);
                Shot(window, $"{tag}-dark-desktop");
            }

            // Ctrl+3 → History (keyboard destinations).
            window.Focus();
            Keyboard.TypeSimultaneously(VirtualKeyShort.CONTROL, VirtualKeyShort.KEY_3);
            Find(window, "HistoryEmptyState");

            // T1 → T12 About shows the core version.
            Activate(Find(window, "Nav_settings"));
            Shot(window, "T1-dark-desktop");

            // W29: the Incognito switch lives in the navigation pane, above Settings; its icon is a
            // vector shape (not a font glyph) and must draw.
            Find(window, "Nav_incognito").Click(); // It never becomes selected, so UIA's Select does nothing.
            Thread.Sleep(500);
            Assert.EndsWith("on", Find(window, "Nav_incognito").Name);
            Shot(window, "T1-incognito-desktop");
            Find(window, "Nav_incognito").Click();

            Activate(Find(window, "Settings_about"));
            var core = Find(window, "CoreVersion");
            Assert.StartsWith("Core ", core.Name);
            Shot(window, "T12-dark-desktop");

            // F1: invoking Settings again on a sub page pops back to the Settings root.
            Activate(Find(window, "Nav_settings"));
            Find(window, "Settings_appearance");
            // T6: Settings › Downloads.
            Activate(Find(window, "Nav_settings"));
            Activate(Find(window, "Settings_downloads"));
            Find(window, "DownloadLocation");
            Shot(window, "T6-dark-desktop");

            // T4: Settings › Reader.
            Activate(Find(window, "Nav_settings"));
            Activate(Find(window, "Settings_reader"));
            Find(window, "DefaultReadingMode");
            Shot(window, "T4-dark-desktop");

            // T3: create a custom folder; it appears under Library in the pane.
            Activate(Find(window, "Nav_settings"));
            Activate(Find(window, "Settings_library"));
            Activate(Find(window, "NewFolder"));
            var nameBox = Find(window, "FolderName").AsTextBox();
            nameBox.Focus();
            nameBox.Enter("Weekend binge");
            Keyboard.Press(VirtualKeyShort.ENTER);
            // The new folder shows up in T3's list (the pane's Library is collapsed on Settings pages).
            var created = Retry.WhileNull(() => window.FindFirstDescendant(cf => cf.ByName("Weekend binge")), Timeout).Result;
            if (created is null)
            {
                Shot(window, "failed-create-folder");
                throw new InvalidOperationException("The new folder didn't appear in Settings › Library.");
            }
            Shot(window, "T3-dark-desktop");

            // T2: Light, then Dark + true black.
            Activate(Find(window, "Nav_settings"));
            Activate(Find(window, "Settings_appearance"));
            Select(Find(window, "Theme_Light"));
            Thread.Sleep(800);
            Shot(window, "T2-light-desktop");
            Activate(Find(window, "Nav_library"));
            Find(window, "LibraryEmptyState");
            Shot(window, "L12-light-desktop");
            Activate(Find(window, "Nav_settings"));
            Shot(window, "T1-light-desktop");

            Activate(Find(window, "Settings_appearance"));
            Select(Find(window, "Theme_Dark"));
            Toggle(Find(window, "TrueBlackToggle"), true);
            Thread.Sleep(800);
            Shot(window, "T2-black-desktop");
            Activate(Find(window, "Nav_library"));
            Find(window, "LibraryEmptyState");
            Shot(window, "L12-black-desktop");

            // M1: Browse → demo source → title → add to a folder → Library and History.
            Activate(Find(window, "Nav_browse"));
            Find(window, "comicly.demo");
            Shot(window, "B1-desktop");
            Activate(Find(window, "comicly.demo"));
            var results = Find(window, "SourceResults");
            var first = Retry.WhileNull(() => results.FindFirstDescendant(cf => cf.ByControlType(ControlType.ListItem)), Timeout).Result
                ?? throw new InvalidOperationException("The demo source showed no titles.");
            Thread.Sleep(1500); // covers
            Shot(window, "B2-desktop");
            Activate(first);
            Find(window, "TitleName");
            Thread.Sleep(1000);
            Shot(window, "M2-desktop");

            // Alpha reader: open the first chapter, see its pages, come back.
            var chapter = Retry.WhileNull(() => Find(window, "Chapters").FindFirstDescendant(cf => cf.ByControlType(ControlType.ListItem)), Timeout).Result
                ?? throw new InvalidOperationException("The title has no chapters.");
            if (chapter.Patterns.ScrollItem.TryGetPattern(out var into))
            {
                into.ScrollIntoView();
                Thread.Sleep(300);
            }
            // W35: a click selects (the selection bar shows); a double click opens the chapter.
            chapter.Click();
            Find(window, "SelectionDownload"); // The bar itself is a panel: no UIA element of its own.
            Shot(window, "M4-selection-desktop");
            chapter.DoubleClick();
            // The first demo title is a webtoon: Automatic opens it as a long strip.
            var strip = Find(window, "ReaderPages");
            Thread.Sleep(2500);
            Shot(window, "R1-strip-desktop");
            // Scrolling to the end of the strip reports the last page (marks the chapter read).
            if (strip.Patterns.Scroll.TryGetPattern(out var scroll))
            {
                // Pages grow as they load: scroll to the bottom again once they have.
                scroll.SetScrollPercent(-1, 100);
                Thread.Sleep(1500);
                scroll.SetScrollPercent(-1, 100);
                Thread.Sleep(1000);
            }
            Shot(window, "R1-end-desktop");
            // W17: the title's reading mode, from the reader's top bar.
            Mouse.MoveTo(window.BoundingRectangle.Left + window.BoundingRectangle.Width / 2, window.BoundingRectangle.Top + 120);
            Activate(Find(window, "ReadingMode"));
            Thread.Sleep(600);
            Shot(window, "R3-mode-desktop");
            var paged = Retry.WhileNull(() => window.Automation.GetDesktop().FindFirstDescendant(cf => cf.ByName("Right to left")), Timeout).Result
                ?? throw new InvalidOperationException("No Right to left item.");
            Activate(paged);
            Find(window, "ReaderSpread");
            // R3: the settings pane; upscaling (preview stand-in) from there.
            Activate(Find(window, "ReaderSettings"));
            Activate(Find(window, "UpscaleTitle"));
            Thread.Sleep(800);
            Shot(window, "R3-desktop");
            Keyboard.Press(VirtualKeyShort.ESCAPE);
            Thread.Sleep(2500);
            Shot(window, "R1-desktop");
            // R4: chapters without leaving the reader.
            Activate(Find(window, "ReaderChapters"));
            Find(window, "ReaderChapterPane");
            Thread.Sleep(800);
            Shot(window, "R4-desktop");
            Keyboard.Press(VirtualKeyShort.ESCAPE);
            Thread.Sleep(400);
            // R7 page menu, then R8 compare.
            var spread = Find(window, "ReaderSpread");
            Mouse.MoveTo(spread.BoundingRectangle.Center());
            Mouse.Click(MouseButton.Right);
            Thread.Sleep(600);
            Shot(window, "R7-desktop");
            var compare = Retry.WhileNull(() => window.Automation.GetDesktop().FindFirstDescendant(cf => cf.ByName("Compare with original")), Timeout).Result;
            if (compare is not null)
            {
                Activate(compare);
                // The compare Grid itself has no UI Automation element; its close button does.
                Find(window, "CloseCompare");
                Thread.Sleep(1500);
                Shot(window, "R8-desktop");
                Keyboard.Press(VirtualKeyShort.ESCAPE);
                Thread.Sleep(400);
            }
            // End, then one more turn: the end-of-chapter page (R5).
            Keyboard.Press(VirtualKeyShort.END);
            Thread.Sleep(800);
            Keyboard.Press(VirtualKeyShort.SPACE);
            // The end page is a panel (no UIA element of its own): look for its text.
            Retry.WhileNull(() => window.FindFirstDescendant(cf => cf.ByName("Finished")), Timeout, throwOnTimeout: true);
            Thread.Sleep(600);
            Shot(window, "R5-desktop");
            Keyboard.Press(VirtualKeyShort.ESCAPE);
            Find(window, "TitleName");
            // M2: the title page offers to continue where reading stopped.
            Find(window, "ResumeReading");
            Thread.Sleep(800);
            Shot(window, "M2-continue-desktop");

            Activate(Find(window, "AddToLibrary"));
            Find(window, "FolderPicker");
            var box = Retry.WhileNull(() => window.FindFirstDescendant(cf => cf.ByControlType(ControlType.CheckBox)), Timeout).Result
                ?? throw new InvalidOperationException("The folder picker has no folders.");
            Toggle(box, true);
            Shot(window, "M9-desktop");
            Keyboard.Press(VirtualKeyShort.ENTER);
            Find(window, "InLibrary");
            Shot(window, "M1-desktop");

            // M2 downloads: queue the unread chapters, then see the marks and the queue (L11).
            Activate(Find(window, "TitleDownload"));
            if (Find(window, "DownloadUnread", optional: true) is { } downloadUnread)
            {
                Activate(downloadUnread);
                Thread.Sleep(3000);
                Shot(window, "M3-downloads-desktop");
                Activate(Find(window, "Nav_downloads"));
                Find(window, "DownloadStorage");
                Thread.Sleep(500);
                Shot(window, "L11-desktop");
                Keyboard.Press(VirtualKeyShort.ESCAPE);
                Find(window, "TitleName");
            }
            else
            {
                // Menu flyouts can sit outside the window's tree; note it without failing the run.
                Shot(window, "note-download-menu-not-found");
                Keyboard.Press(VirtualKeyShort.ESCAPE);
            }
            Activate(Find(window, "Nav_library"));
            Retry.WhileNull(() => Find(window, "LibraryGrid").FindFirstDescendant(cf => cf.ByControlType(ControlType.ListItem)), Timeout, throwOnTimeout: true);
            Thread.Sleep(1500);
            Shot(window, "L1-desktop");
            Activate(Find(window, "Nav_history"));
            Retry.WhileNull(() => Find(window, "HistoryList").FindFirstDescendant(cf => cf.ByControlType(ControlType.ListItem)), Timeout, throwOnTimeout: true);
            Shot(window, "H1-desktop");
            Activate(Find(window, "Nav_search"));
            var query = Find(window, "SearchQuery").AsTextBox();
            query.Focus();
            query.Enter("a");
            Keyboard.Press(VirtualKeyShort.ENTER);
            Thread.Sleep(2500);
            Shot(window, "S1-desktop");

            // Compact window (600 × 900): pane collapses to the hamburger.
            Resize(window, 600, 900);
            Thread.Sleep(800);
            Shot(window, "L12-black-compact");
            Find(window, "CompactSearch");
            Toggle(FindAfterSettings(window), false);
            Thread.Sleep(800);
            Shot(window, "T2-dark-compact");
        }
        finally
        {
            try { if (!process.HasExited) { process.Kill(); } } catch (Exception) { }
            if (Environment.GetEnvironmentVariable("COMICLY_UI_DATA") is not { Length: > 0 })
            {
                try { Directory.Delete(dataDir, true); } catch (Exception) { }
            }
        }
    }

    // Waits for the main window; if the app dies first, the failure says why (exit code + crash.log).
    private static Window WaitForWindow(Process process, UIA3Automation automation, string dataDir)
    {
        var deadline = DateTime.UtcNow + TimeSpan.FromSeconds(90);
        Exception? last = null;
        while (DateTime.UtcNow < deadline)
        {
            if (process.HasExited)
            {
                var log = Path.Combine(dataDir, "crash.log");
                var details = File.Exists(log) ? File.ReadAllText(log) : "(no crash.log)";
                throw new InvalidOperationException($"Comicly exited before showing a window (exit code 0x{process.ExitCode:X8}).\n{details}");
            }
            try
            {
                var w = automation.GetDesktop().FindFirstChild(cf =>
                    cf.ByProcessId(process.Id).And(cf.ByControlType(ControlType.Window)));
                if (w is not null)
                {
                    return w.AsWindow();
                }
            }
            catch (Exception e)
            {
                last = e;
            }
            Thread.Sleep(500);
        }
        throw new InvalidOperationException("Comicly's window didn't appear within 90 s.", last);
    }

    private static void AssertSelected(Window window, string automationId)
    {
        var selected = Retry.WhileFalse(
            () => Find(window, automationId).Patterns.SelectionItem.PatternOrDefault?.IsSelected.ValueOrDefault == true,
            TimeSpan.FromSeconds(5)).Result;
        if (!selected)
        {
            Shot(window, "failed-selected-" + automationId);
        }
        Assert.True(selected, $"{automationId} should be the selected navigation item.");
    }

    private static void PassOnboarding(Window window)
    {
        Activate(Find(window, "OnboardingPrimary")); // O1 Get started
        Find(window, "OnboardingConnectTracker");
        Activate(Find(window, "OnboardingSkip"));    // O2 Skip
        Find(window, "OnboardingAddList");
        Activate(Find(window, "OnboardingSkip"));    // O4 Later
        Find(window, "OnboardingUpscaleDevice");
        Activate(Find(window, "OnboardingPrimary")); // O6 Finish
    }

    // In compact mode Settings is reached through Ctrl+5.
    private static AutomationElement FindAfterSettings(Window window)
    {
        window.Focus();
        Keyboard.TypeSimultaneously(VirtualKeyShort.CONTROL, VirtualKeyShort.KEY_5);
        Activate(Find(window, "Settings_appearance"));
        return Find(window, "TrueBlackToggle");
    }

    private static AutomationElement Find(Window window, string automationId) =>
        Find(window, automationId, optional: false)!;

    private static AutomationElement? Find(Window window, string automationId, bool optional)
    {
        var result = Retry.WhileNull(
            () => window.FindFirstDescendant(cf => cf.ByAutomationId(automationId)),
            optional ? TimeSpan.FromSeconds(2) : Timeout);
        if (result.Result is null && !optional)
        {
            Shot(window, "failed-" + automationId);
            throw new InvalidOperationException($"Element '{automationId}' not found.");
        }
        return result.Result;
    }

    private static void Activate(AutomationElement e)
    {
        // Rows below the fold (the CI screen is small) must be scrolled into view first.
        if (e.Patterns.ScrollItem.TryGetPattern(out var scroll))
        {
            try { scroll.ScrollIntoView(); Thread.Sleep(200); } catch (Exception) { }
        }
        if (e.Patterns.Invoke.TryGetPattern(out var invoke))
        {
            try
            {
                invoke.Invoke();
            }
            catch (InvalidCastException)
            {
                // Some WinUI peers fail UIA Invoke across the COM boundary; a real click works.
                e.Click();
            }
        }
        else if (e.Patterns.SelectionItem.TryGetPattern(out var select))
        {
            try { select.Select(); } catch (Exception) { e.Click(); }
        }
        else
        {
            e.Click();
        }
        Thread.Sleep(400);
    }

    private static void Select(AutomationElement e)
    {
        try
        {
            if (e.Patterns.SelectionItem.TryGetPattern(out var select))
            {
                select.Select();
                return;
            }
        }
        catch (Exception)
        {
            // Segmented items sometimes reject UIA Select; click instead.
        }
        e.Click();
    }

    private static void Toggle(AutomationElement e, bool on)
    {
        var toggle = e.Patterns.Toggle.Pattern;
        if ((toggle.ToggleState.Value == ToggleState.On) != on)
        {
            toggle.Toggle();
        }
    }

    private static void Resize(Window window, int width, int height)
    {
        if (window.Patterns.Window.TryGetPattern(out var w) && w.WindowVisualState.Value != WindowVisualState.Normal)
        {
            w.SetWindowVisualState(WindowVisualState.Normal);
        }
        window.Patterns.Transform.Pattern.Move(0, 0);
        window.Patterns.Transform.Pattern.Resize(width, height);
        Thread.Sleep(500);
    }

    private static void Shot(Window window, string name)
    {
        try
        {
            Thread.Sleep(300);
            Capture.Element(window).ToFile(Path.Combine(ShotDir, name + ".png"));
        }
        catch (Exception)
        {
            // Screenshots are a bonus; never fail the test on them.
        }
    }
}
