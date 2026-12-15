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
        SecondaryButton.Content = step.SecondaryText;
        SecondaryButton.Visibility = step.SecondaryText is null ? Visibility.Collapsed : Visibility.Visible;
        SkipButton.Content = step.SkipText;
        AutomationProperties.SetName(SkipButton, step.SkipText);
        NoteText.Text = step.Note ?? "";
        NoteText.Visibility = step.Note is null ? Visibility.Collapsed : Visibility.Visible;
        BackButton.Visibility = _vm.CanGoBack ? Visibility.Visible : Visibility.Collapsed;
        ComingInfo.IsOpen = false;
        StepBody.Content = step.Kind switch
        {
            OnboardingStepKind.Welcome => WelcomeBody(),
            OnboardingStepKind.Sources => SourcesBody(),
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
    private static StackPanel WelcomeBody()
    {
        var panel = new StackPanel { Spacing = 16 };
        foreach (var (glyph, title, text) in new[]
        {
            ("", "Your tracker is the hub", "Pick one tracker. Lists come in, progress goes out."),
            ("", "Sharper pages on device", "Optional AI upscaling on your NPU or GPU."),
            ("", "Bring your own sources", "Aidoku-compatible source lists, starting with Comix."),
        })
        {
            panel.Children.Add(Feature(glyph, title, text));
        }
        return panel;
    }

    // O4: the user's source lists (Comicly Official first) and their sources, with Install.
    private StackPanel SourcesBody()
    {
        var panel = new StackPanel { Spacing = 8 };
        AutomationProperties.SetAutomationId(panel, "OnboardingSources");
        _sourcesPanel = panel;
        _ = FillSourcesAsync();
        return panel;
    }

    private StackPanel? _sourcesPanel;
    private SourceListsViewModel? _lists;
    private BrowseViewModel? _sources;

    private async Task FillSourcesAsync()
    {
        if (_sourcesPanel is not { } panel)
        {
            return;
        }
        if (_lists is null)
        {
            _lists = new SourceListsViewModel(App.Core);
            _sources = new BrowseViewModel(App.Core);
            // Installing or adding a list re-renders the step.
            App.Core.SourcesChanged += async (_, _) =>
            {
                if (_vm?.Current?.Kind == OnboardingStepKind.Sources)
                {
                    await FillSourcesAsync();
                }
            };
        }
        await _sources!.LoadAsync();
        await _lists.LoadAsync();

        panel.Children.Clear();
        if ((_lists.ErrorMessage ?? _sources.ErrorMessage) is { } error)
        {
            panel.Children.Add(new InfoBar { IsOpen = true, IsClosable = false, Severity = InfoBarSeverity.Error, Message = error });
        }
        var all = _sources.Installed.Concat(_sources.Available).ToList();
        foreach (var list in _lists.Lists.OrderByDescending(l => l.Official))
        {
            panel.Children.Add(Option("\uE8FD", list.Name, list.Official ? "Maintained by the Comicly project" : list.Url, selected: list.Official));
            foreach (var source in all.Where(s => s.Info.ListUrl == list.Url))
            {
                panel.Children.Add(SourceRow(source));
            }
        }
        panel.Children.Add(AddListRow());
    }

    private Border SourceRow(SourceRowViewModel source)
    {
        var g = new Grid { ColumnSpacing = 14, Margin = new Thickness(36, 0, 0, 0) };
        g.ColumnDefinitions.Add(new ColumnDefinition());
        g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var t = new StackPanel();
        t.Children.Add(new TextBlock { Text = source.Name, Style = StyleOf("BodyStrongTextBlockStyle") });
        t.Children.Add(new TextBlock { Text = source.Subtitle, Style = StyleOf("SecondaryBodyTextStyle") });
        g.Children.Add(t);
        FrameworkElement action;
        if (source.Installed)
        {
            action = new TextBlock { Text = "Installed", VerticalAlignment = VerticalAlignment.Center, Style = StyleOf("AccentBodyTextStyle") };
        }
        else
        {
            var install = new Button { Content = "Install", Style = StyleOf("AccentButtonStyle") };
            AutomationProperties.SetName(install, source.InstallLabel);
            AutomationProperties.SetAutomationId(install, "OnboardingInstall_" + source.Id);
            install.Click += async (_, _) =>
            {
                install.IsEnabled = false;
                if (await _sources!.InstallAsync(source) is { } error)
                {
                    install.IsEnabled = true;
                    ToolTipService.SetToolTip(install, error);
                }
            };
            action = install;
        }
        Grid.SetColumn(action, 1);
        g.Children.Add(action);
        AutomationProperties.SetName(g, source.AutomationName);
        return new Border { Style = StyleOf("OptionCardStyle"), Child = g };
    }

    private Border AddListRow()
    {
        var panel = new StackPanel { Spacing = 8 };
        panel.Children.Add(new TextBlock { Text = "Add a list by URL", Style = StyleOf("BodyStrongTextBlockStyle") });
        var row = new Grid { ColumnSpacing = 8 };
        row.ColumnDefinitions.Add(new ColumnDefinition());
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var box = new TextBox { PlaceholderText = "Any Aidoku-compatible source list", InputScope = new Microsoft.UI.Xaml.Input.InputScope { Names = { new Microsoft.UI.Xaml.Input.InputScopeName(Microsoft.UI.Xaml.Input.InputScopeNameValue.Url) } } };
        AutomationProperties.SetName(box, "Source list address");
        var add = new Button { Content = "Add" };
        AutomationProperties.SetAutomationId(add, "OnboardingAddList");
        AutomationProperties.SetName(add, "Add source list");
        var error = new TextBlock { Style = StyleOf("DangerBodyTextStyle"), TextWrapping = TextWrapping.Wrap, Visibility = Visibility.Collapsed };
        add.Click += async (_, _) =>
        {
            _lists!.NewUrl = box.Text;
            add.IsEnabled = false;
            var message = await _lists.AddAsync();
            add.IsEnabled = true;
            error.Text = message ?? "";
            error.Visibility = message is null ? Visibility.Collapsed : Visibility.Visible;
        };
        Grid.SetColumn(add, 1);
        row.Children.Add(box);
        row.Children.Add(add);
        panel.Children.Add(row);
        panel.Children.Add(error);
        return new Border { Style = StyleOf("OptionCardStyle"), Child = panel };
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

    private static Border Option(string glyph, string title, string text, bool selected)
    {
        var g = new Grid { ColumnSpacing = 14 };
        g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        g.ColumnDefinitions.Add(new ColumnDefinition());
        g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        g.Children.Add(new FontIcon { Glyph = glyph, FontSize = 22 });
        var t = new StackPanel();
        t.Children.Add(new TextBlock { Text = title, Style = StyleOf("BodyStrongTextBlockStyle") });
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
        AutomationProperties.SetName(b, $"{title}, {text}{(selected ? ", selected" : "")}");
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

    // "Import a backup" on Welcome: arrives in M5.
    private void OnSecondaryClick(object sender, RoutedEventArgs e) => ComingInfo.IsOpen = true;
}
