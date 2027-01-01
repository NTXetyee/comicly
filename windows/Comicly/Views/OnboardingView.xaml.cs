using Comicly.Services;
using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;

namespace Comicly.Views;

public sealed partial class OnboardingView : UserControl
{
    private OnboardingViewModel? _vm;

    public OnboardingView()
    {
        InitializeComponent();
    }

    public void Attach(OnboardingViewModel vm)
    {
        _vm = vm;
        vm.PropertyChanged += (_, e) =>
        {
            if (e.PropertyName is nameof(OnboardingViewModel.Index) or nameof(OnboardingViewModel.Current))
            {
                Render();
            }
        };
        Render();
    }

    private void Render()
    {
        if (_vm?.Current is not { } step)
        {
            return;
        }
        TitleText.Text = step.Title;
        BodyText.Text = step.Text;
        PrimaryButton.Content = step.PrimaryText;
        AutomationProperties.SetName(PrimaryButton, step.PrimaryText);
        SkipButton.Content = step.SkipText;
        AutomationProperties.SetName(SkipButton, step.SkipText);
        NoteText.Text = step.Note ?? "";
        NoteText.Visibility = step.Note is null ? Visibility.Collapsed : Visibility.Visible;
        BackButton.Visibility = _vm.CanGoBack ? Visibility.Visible : Visibility.Collapsed;
        SkipButton.Visibility = Visibility.Visible;
        if (step.Kind != OnboardingStepKind.FirstSync)
        {
            _firstSync?.Dispose();
            _firstSync = null;
        }
        StepBody.Content = step.Kind switch
        {
            OnboardingStepKind.Welcome => WelcomeBody(),
            OnboardingStepKind.Sources => SourcesBody(),
            OnboardingStepKind.Tracker => TrackerBody(),
            OnboardingStepKind.FirstSync => FirstSyncBody(),
            OnboardingStepKind.Upscaling => UpscalingBody(),
            _ => null,
        };
        RenderDots();
        PanelScroller.ChangeView(null, 0, null, true);
        AutomationProperties.SetName(this, $"{step.Title}, {_vm.ProgressText}");
    }

    private void RenderDots()
    {
        Dots.Children.Clear();
        for (var i = 0; i < _vm!.Steps.Count; i++)
        {
            var on = i == _vm.Index;
            Dots.Children.Add(new Border { Style = StyleOf(on ? "StepDotCurrentStyle" : "StepDotStyle") });
        }
        AutomationProperties.SetName(Dots, _vm.ProgressText);
    }

    // O1: three features (design obWelcome).
    private StackPanel WelcomeBody()
    {
        var panel = new StackPanel { Spacing = 16 };
        foreach (var (glyph, title, text) in new[]
        {
            ("", L.T("Your tracker is the hub"), L.T("Pick one tracker: AniList, MyAnimeList, Kitsu, MangaUpdates or MangaBaka. Lists come in, progress goes out.")),
            ("", L.T("Bring your own sources"), L.T("Add any Aidoku-compatible source list or source file.")),
            ("", L.T("Sharper pages on device"), L.T("Optional AI upscaling on this PC.")),
        })
        {
            panel.Children.Add(Feature(glyph, title, text));
        }
        // Moving in with a backup: it opens right here, and setup goes on after it.
        var open = new Button { Content = L.T("Open a backup…") };
        AutomationProperties.SetAutomationId(open, "OnboardingImport");
        var row = new StackPanel { Spacing = 8, Margin = new Thickness(0, 8, 0, 0) };
        row.Children.Add(new TextBlock
        {
            Text = L.T("Coming from Mihon, Tachiyomi, Aidoku, Paperback or another PC?"),
            Style = StyleOf("SecondaryBodyTextStyle"),
            TextWrapping = TextWrapping.Wrap,
        });
        row.Children.Add(open);
        // Kept, so the result is still there after going on and coming back.
        _import ??= NewImport();
        (_import.Parent as Panel)?.Children.Remove(_import);
        row.Children.Add(_import);
        void Update()
        {
            open.IsEnabled = _import.ViewModel.CanOpen;
            PrimaryButton.IsEnabled = _import.ViewModel.CanOpen;
            SkipButton.IsEnabled = _import.ViewModel.CanOpen;
        }
        _importChanged = Update;
        Update();
        open.Click += async (_, _) => await _import.PickAsync();
        panel.Children.Add(row);
        return panel;
    }

    private Controls.ImportPanel? _import;
    private Action? _importChanged;

    private Controls.ImportPanel NewImport()
    {
        var panel = new Controls.ImportPanel();
        panel.StageChanged += (_, _) => _importChanged?.Invoke();
        return panel;
    }

    // O2/O3: pick the preferred tracker and sign in to it. The ones not picked are edited by hand.
    private StackPanel TrackerBody()
    {
        var panel = new StackPanel { Spacing = 12 };
        var choices = new RadioButtons { Header = L.T("Preferred tracker") };
        AutomationProperties.SetAutomationId(choices, "OnboardingTrackerChoice");
        foreach (var t in App.Core.PreferredChoices)
        {
            var name = ViewModels.Models.TrackerNames.Name(t);
            var content = new StackPanel();
            content.Children.Add(new TextBlock { Text = name, Style = StyleOf("BodyStrongTextBlockStyle") });
            content.Children.Add(new TextBlock { Text = OnboardingTracker.ChoiceText(t), Style = StyleOf("SecondaryBodyTextStyle"), TextWrapping = TextWrapping.Wrap });
            var radio = new RadioButton { Content = content, Tag = t };
            AutomationProperties.SetName(radio, $"{name}. {OnboardingTracker.ChoiceText(t)}");
            AutomationProperties.SetAutomationId(radio, $"OnboardingTracker_{t}");
            choices.Items.Add(radio);
        }
        choices.SelectedIndex = Math.Max(0, Array.IndexOf(App.Core.PreferredChoices, App.Core.Preferred));
        panel.Children.Add(choices);

        var card = new Grid { ColumnSpacing = 14 };
        card.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        card.ColumnDefinitions.Add(new ColumnDefinition());
        card.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        card.Children.Add(new FontIcon { Glyph = "\uE895", FontSize = 22, Style = StyleOf("AccentGlyphStyle"), VerticalAlignment = VerticalAlignment.Top });
        var text = new StackPanel { Spacing = 2 };
        var chosenName = new TextBlock { Style = StyleOf("BodyStrongTextBlockStyle") };
        text.Children.Add(chosenName);
        text.Children.Add(new TextBlock { Text = OnboardingTracker.PreferredText, Style = StyleOf("SecondaryBodyTextStyle"), TextWrapping = TextWrapping.Wrap });
        var status = new TextBlock { Text = OnboardingTracker.Status(null), Style = StyleOf("SecondaryBodyTextStyle"), TextWrapping = TextWrapping.Wrap };
        AutomationProperties.SetLiveSetting(status, Microsoft.UI.Xaml.Automation.Peers.AutomationLiveSetting.Polite);
        AutomationProperties.SetAutomationId(status, "OnboardingTrackerStatus");
        text.Children.Add(status);
        Grid.SetColumn(text, 1);
        card.Children.Add(text);
        var connect = new Button { Content = L.T("Connect"), VerticalAlignment = VerticalAlignment.Center };
        AutomationProperties.SetAutomationId(connect, "OnboardingConnectTracker");
        Grid.SetColumn(connect, 2);
        card.Children.Add(connect);
        var vm = new TrackingViewModel(App.Core);
        Comicly.Core.Tracker Chosen() => choices.SelectedItem is RadioButton { Tag: Comicly.Core.Tracker t } ? t : App.Core.Preferred;
        async Task ShowAsync()
        {
            var tracker = Chosen();
            var name = ViewModels.Models.TrackerNames.Name(tracker);
            chosenName.Text = name;
            AutomationProperties.SetName(connect, L.F($"Connect {name}"));
            Comicly.Core.TrackerAccount? account = null;
            try
            {
                account = await App.Core.GetTrackerAccountAsync(tracker);
                // Already signed in to the one picked: it becomes the preferred tracker now.
                if (account is not null && App.Core.Preferred != tracker)
                {
                    await App.Core.SetPreferredTrackerAsync(tracker);
                }
            }
            catch (ViewModels.Models.CoreFailure e)
            {
                status.Text = e.Message;
            }
            if (account is null || App.Core.Preferred == tracker)
            {
                status.Text = vm.ErrorMessage is { Length: > 0 } error && account is null ? error : OnboardingTracker.Status(account?.Name);
            }
            connect.Visibility = account is null ? Visibility.Visible : Visibility.Collapsed;
            if (_vm?.Current?.Kind == OnboardingStepKind.Tracker)
            {
                var primary = account is not null && App.Core.Preferred == tracker ? L.F($"Continue with {name}") : _vm.Current.PrimaryText;
                PrimaryButton.Content = primary;
                AutomationProperties.SetName(PrimaryButton, primary);
            }
            if (account is not null && App.Core.Preferred == tracker)
            {
                _vm?.AddFirstSync();
                RenderDots();
            }
        }
        _ = ShowAsync();
        choices.SelectionChanged += async (_, _) => await ShowAsync();
        connect.Click += async (_, _) =>
        {
            connect.IsEnabled = false;
            choices.IsEnabled = false;
            await TrackingSettingsPage.ConnectAsync(this, Chosen(), vm, sync: false);
            connect.IsEnabled = true;
            choices.IsEnabled = true;
            await ShowAsync();
        };
        panel.Children.Add(new Border { Style = StyleOf("OptionCardSelectedStyle"), Child = card });
        panel.Children.Add(new TextBlock { Text = OnboardingTracker.OthersText, Style = StyleOf("SecondaryBodyTextStyle"), TextWrapping = TextWrapping.Wrap });
        return panel;
    }

    // O5: the first sync, after a tracker was connected in setup. Leaving it keeps the work going.
    private SyncProgressViewModel? _firstSync;

    private Controls.SyncProgressPanel FirstSyncBody()
    {
        _firstSync?.Dispose();
        var vm = _firstSync = new SyncProgressViewModel(App.Core, App.Sync, App.Core.Preferred);
        TitleText.Text = vm.Title;
        BodyText.Text = vm.Intro;
        SkipButton.Visibility = Visibility.Collapsed;
        void Primary()
        {
            PrimaryButton.Content = vm.CloseText;
            AutomationProperties.SetName(PrimaryButton, vm.CloseText);
        }
        Primary();
        vm.PropertyChanged += (_, e) =>
        {
            if (e.PropertyName == nameof(SyncProgressViewModel.CloseText) && _vm?.Current?.Kind == OnboardingStepKind.FirstSync)
            {
                Primary();
            }
        };
        _ = vm.StartAsync(pull: true);
        return new Controls.SyncProgressPanel(vm);
    }

    // O4 (owner decision 21): Comicly ships with no sources. Two ways in: a list URL or a source file.
    private StackPanel SourcesBody()
    {
        _lists ??= new SourceListsViewModel(App.Core);
        _sources ??= new BrowseViewModel(App.Core);
        var panel = new StackPanel { Spacing = 8 };
        panel.Children.Add(AddListRow());
        panel.Children.Add(InstallFileRow());
        return panel;
    }

    private SourceListsViewModel? _lists;
    private BrowseViewModel? _sources;

    private Border InstallFileRow()
    {
        var panel = new StackPanel { Spacing = 8 };
        panel.Children.Add(new TextBlock { Text = L.T("Install source files"), Style = StyleOf("BodyStrongTextBlockStyle") });
        panel.Children.Add(new TextBlock { Text = L.T("One or more Aidoku source packages (.aix) you downloaded."), Style = StyleOf("SecondaryBodyTextStyle"), TextWrapping = TextWrapping.Wrap });
        var pick = new Button { Content = L.T("Choose files…") };
        AutomationProperties.SetAutomationId(pick, "OnboardingInstallFile");
        var result = new TextBlock { TextWrapping = TextWrapping.Wrap, Visibility = Visibility.Collapsed };
        AutomationProperties.SetLiveSetting(result, Microsoft.UI.Xaml.Automation.Peers.AutomationLiveSetting.Polite);
        pick.Click += async (_, _) =>
        {
            var files = await App.MainWindow.PickSourceFilesAsync();
            if (await _sources!.InstallFilesAsync(files) is not { } summary)
            {
                return;
            }
            result.Text = summary;
            result.Style = StyleOf(_sources.LastInstallHadFailures ? "DangerBodyTextStyle" : "AccentBodyTextStyle");
            result.Visibility = Visibility.Visible;
        };
        panel.Children.Add(pick);
        panel.Children.Add(result);
        return new Border { Style = StyleOf("OptionCardStyle"), Child = panel };
    }

    private Border AddListRow()
    {
        var panel = new StackPanel { Spacing = 8 };
        panel.Children.Add(new TextBlock { Text = L.T("Add a list by URL"), Style = StyleOf("BodyStrongTextBlockStyle") });
        panel.Children.Add(new TextBlock { Text = L.T("Paste the address of an Aidoku-compatible source list."), Style = StyleOf("SecondaryBodyTextStyle"), TextWrapping = TextWrapping.Wrap });
        var row = new Grid { ColumnSpacing = 8 };
        row.ColumnDefinitions.Add(new ColumnDefinition());
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var box = new TextBox { PlaceholderText = L.T("Any Aidoku-compatible source list"), InputScope = new Microsoft.UI.Xaml.Input.InputScope { Names = { new Microsoft.UI.Xaml.Input.InputScopeName(Microsoft.UI.Xaml.Input.InputScopeNameValue.Url) } } };
        AutomationProperties.SetName(box, L.T("Source list address"));
        var add = new Button { Content = L.T("Add") };
        AutomationProperties.SetAutomationId(add, "OnboardingAddList");
        AutomationProperties.SetName(add, L.T("Add source list"));
        var error = new TextBlock { TextWrapping = TextWrapping.Wrap, Visibility = Visibility.Collapsed };
        AutomationProperties.SetLiveSetting(error, Microsoft.UI.Xaml.Automation.Peers.AutomationLiveSetting.Polite);
        box.IsSpellCheckEnabled = false;
        // W5: lists added here stay listed under the field (name and source count), so it is
        // clear the add worked. Clearing the box raises TextChanged later, so only errors are
        // hidden on edit.
        var added = new StackPanel { Spacing = 4 };
        AutomationProperties.SetLiveSetting(added, Microsoft.UI.Xaml.Automation.Peers.AutomationLiveSetting.Polite);
        void ShowAdded()
        {
            added.Children.Clear();
            foreach (var list in _lists!.Lists)
            {
                var line = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 8 };
                line.Children.Add(new FontIcon { Glyph = "\uE73E", FontSize = 14, Style = StyleOf("AccentGlyphStyle") });
                var count = list.SourceCount == 1 ? L.T("1 source") : L.F($"{list.SourceCount} sources");
                var text = list.HasError ? L.F($"{list.Name} · couldn't be read") : $"{list.Name} · {count}";
                line.Children.Add(new TextBlock { Text = text, Style = StyleOf("BodyTextBlockStyle") });
                AutomationProperties.SetName(line, L.F($"Added {text}"));
                added.Children.Add(line);
            }
            added.Visibility = added.Children.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
        }
        _ = _lists!.LoadAsync().ContinueWith(_ => ShowAdded(), TaskScheduler.FromCurrentSynchronizationContext());
        box.TextChanged += (_, _) =>
        {
            if (box.Text.Length > 0)
            {
                error.Visibility = Visibility.Collapsed;
            }
        };
        async Task AddAsync()
        {
            if (!add.IsEnabled)
            {
                return;
            }
            _lists!.NewUrl = box.Text;
            add.IsEnabled = false;
            var message = await _lists.AddAsync();
            add.IsEnabled = true;
            if (message is null)
            {
                box.Text = "";
                error.Text = L.T("Added. Install its sources from Browse.");
                error.Style = StyleOf("AccentBodyTextStyle");
                ShowAdded();
            }
            else
            {
                error.Text = message;
                error.Style = StyleOf("DangerBodyTextStyle");
            }
            error.Visibility = Visibility.Visible;
        }
        add.Click += async (_, _) => await AddAsync();
        // B6: TextBox marks Enter as handled, so listen to handled key presses too.
        box.AddHandler(KeyDownEvent, new Microsoft.UI.Xaml.Input.KeyEventHandler(async (_, e) =>
        {
            if (e.Key == Windows.System.VirtualKey.Enter)
            {
                e.Handled = true;
                await AddAsync();
            }
        }), handledEventsToo: true);
        Grid.SetColumn(add, 1);
        row.Children.Add(box);
        row.Children.Add(add);
        panel.Children.Add(row);
        panel.Children.Add(error);
        panel.Children.Add(added);
        return new Border { Style = StyleOf("OptionCardStyle"), Child = panel };
    }

    // O6: what this device can do; upscaling stays off unless turned on here.
    private StackPanel UpscalingBody()
    {
        var panel = new StackPanel { Spacing = 12 };
        var device = new ContentControl { HorizontalContentAlignment = HorizontalAlignment.Stretch };
        var toggle = new ToggleSwitch { OnContent = L.T("On"), OffContent = L.T("Off"), Header = L.T("Upscale while reading") };
        AutomationProperties.SetAutomationId(toggle, "OnboardingUpscaleToggle");
        AutomationProperties.SetName(toggle, L.T("Upscale while reading"));
        var hint = new TextBlock { Text = L.T("You can also turn it on for one title, from the reader's settings."), Style = StyleOf("SecondaryBodyTextStyle"), TextWrapping = TextWrapping.Wrap };
        void Show()
        {
            if (_vm?.Current?.Kind != OnboardingStepKind.Upscaling)
            {
                Upscaler.Changed -= OnChanged;
                return;
            }
            var probe = Upscaler.Probe;
            var path = probe?.Device switch
            {
                UpscaleDevice.Npu => probe.Npu,
                UpscaleDevice.Gpu => probe.Gpu,
                UpscaleDevice.Cpu => probe.Cpu,
                _ => null,
            };
            // Only Anime4K can run (a GPU too slow for animevideov3): that's what O6 offers.
            var anime4kOnly = path is null && Upscaler.IsAvailable(Comicly.Core.UpscaleModel.Anime4K);
            if (anime4kOnly)
            {
                path = probe!.Anime4K;
            }
            if (Upscaler.Available && path?.TileMs is { } tile)
            {
                var ms = anime4kOnly ? Upscaler.Anime4KPageMs(tile) : Upscaler.PageMs(tile);
                device.Content = Option(probe!.Device == UpscaleDevice.Npu ? "\uE964" : probe.Device == UpscaleDevice.Cpu ? "\uE9D9" : "\uE7F4",
                    anime4kOnly ? L.F($"{Upscaler.DeviceLabelFor(Comicly.Core.UpscaleModel.Anime4K)} found · Anime4K")
                    : Upscaler.OnCpu ? L.T("Runs on the CPU") : L.F($"{Upscaler.DeviceLabel} found"),
                    L.F($"{path.Name} · about {(ms >= 1000 ? L.F($"{ms / 1000:0.#} s") : $"{ms:0} ms")} a page"), true, "OnboardingUpscaleDevice");
            }
            else
            {
                device.Content = Option("\uE7BA",
                    Upscaler.IsProbing || probe is null ? L.T("Checking this device…") : L.T("This device can't upscale"),
                    Upscaler.IsProbing || probe is null ? L.T("This takes a few seconds.") : L.T("Upscaling stays off."),
                    false, "OnboardingUpscaleDevice");
            }
            toggle.Visibility = hint.Visibility = Upscaler.Available ? Visibility.Visible : Visibility.Collapsed;
            // On the processor it's slow: say so next to the switch, with this PC's time a page.
            var slow = Upscaler.SlowWarningFor(Comicly.Core.UpscaleModel.AnimeVideoV3);
            hint.Text = slow.Length > 0 ? slow + " " + L.T("You can also turn it on for one title, from the reader's settings.")
                : L.T("You can also turn it on for one title, from the reader's settings.");
        }
        void OnChanged() => DispatcherQueue.TryEnqueue(Show);
        Upscaler.Changed += OnChanged;
        toggle.Toggled += async (_, _) =>
        {
            var s = await App.Core.GetUpscaleSettingsAsync();
            if (s.WhileReading != toggle.IsOn)
            {
                await App.Core.SetUpscaleSettingsAsync(s with { WhileReading = toggle.IsOn });
            }
        };
        Show();
        panel.Children.Add(device);
        panel.Children.Add(toggle);
        panel.Children.Add(hint);
        return panel;
    }

    private static Grid Feature(string glyph, string title, string text)
    {
        var g = new Grid { ColumnSpacing = 14 };
        g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        g.ColumnDefinitions.Add(new ColumnDefinition());
        g.Children.Add(new FontIcon { Glyph = glyph, FontSize = 22, Style = StyleOf("AccentGlyphStyle"), VerticalAlignment = VerticalAlignment.Top });
        var t = new StackPanel { Spacing = 2 };
        t.Children.Add(new TextBlock { Text = title, Style = StyleOf("BodyStrongTextBlockStyle"), TextWrapping = TextWrapping.Wrap });
        t.Children.Add(new TextBlock { Text = text, Style = StyleOf("SecondaryBodyTextStyle"), TextWrapping = TextWrapping.Wrap });
        Grid.SetColumn(t, 1);
        g.Children.Add(t);
        AutomationProperties.SetName(g, $"{title}. {text}");
        return g;
    }

    private static Border Option(string glyph, string title, string text, bool selected, string? id = null)
    {
        var g = new Grid { ColumnSpacing = 14 };
        g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        g.ColumnDefinitions.Add(new ColumnDefinition());
        g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        g.Children.Add(new FontIcon { Glyph = glyph, FontSize = 22 });
        var t = new StackPanel();
        var heading = new TextBlock { Text = title, Style = StyleOf("BodyStrongTextBlockStyle") };
        if (id is not null)
        {
            AutomationProperties.SetAutomationId(heading, id); // UI tests find the step by it
        }
        t.Children.Add(heading);
        t.Children.Add(new TextBlock { Text = text, Style = StyleOf("SecondaryBodyTextStyle"), TextWrapping = TextWrapping.Wrap });
        Grid.SetColumn(t, 1);
        g.Children.Add(t);
        if (selected)
        {
            var check = new FontIcon { Glyph = "", FontSize = 16, Style = StyleOf("AccentGlyphStyle") };
            Grid.SetColumn(check, 2);
            g.Children.Add(check);
        }
        var b = new Border { Style = StyleOf(selected ? "OptionCardSelectedStyle" : "OptionCardStyle"), Child = g };
        AutomationProperties.SetName(b, $"{title}, {text}{(selected ? ", " + L.T("selected") : "")}");
        return b;
    }

    private static Style StyleOf(string key) => (Style)Application.Current.Resources[key];

    private void OnSizeChanged(object sender, SizeChangedEventArgs e)
    {
        var wide = e.NewSize.Width >= 900;
        ArtPanel.Visibility = wide ? Visibility.Visible : Visibility.Collapsed;
        ArtColumn.Width = wide ? new GridLength(1, GridUnitType.Star) : new GridLength(0);
    }

    private async void OnPrimaryClick(object sender, RoutedEventArgs e)
    {
        if (_vm is not null)
        {
            await _vm.NextAsync();
        }
    }

    private async void OnSkipClick(object sender, RoutedEventArgs e)
    {
        if (_vm is not null)
        {
            await _vm.SkipAsync();
        }
    }

    private void OnBackClick(object sender, RoutedEventArgs e) => _vm?.Back();

}
