using System.ComponentModel;
using Comicly.ViewModels;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Navigation;

namespace Comicly.Views;

public sealed partial class TitlePage : Page, INotifyPropertyChanged
{
    public TitlePage()
    {
        InitializeComponent();
    }

    public TitleViewModel ViewModel { get; private set; } = null!;

    public bool NotInLibrary => ViewModel is { HasDetails: true, InLibrary: false };

    public string TagsText => ViewModel is null || ViewModel.Tags.Count == 0 ? "" : string.Join(" · ", ViewModel.Tags);

    public event PropertyChangedEventHandler? PropertyChanged;

    protected override async void OnNavigatedTo(NavigationEventArgs e)
    {
        base.OnNavigatedTo(e);
        ViewModel = new TitleViewModel(App.Core, e.Parameter as TitleRef ?? new TitleRef("", ""));
        ViewModel.PropertyChanged += (_, args) =>
        {
            if (args.PropertyName is nameof(TitleViewModel.InLibrary) or nameof(TitleViewModel.HasDetails) or nameof(TitleViewModel.Details))
            {
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(NotInLibrary)));
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(TagsText)));
            }
        };
        Bindings.Update();
        await ViewModel.LoadAsync();
    }

    // B15: More/Less only when six lines don't hold the whole description.
    private void OnDescriptionTrimmedChanged(TextBlock sender, IsTextTrimmedChangedEventArgs args)
    {
        if (DescriptionText.MaxLines != 0)
        {
            MoreButton.Visibility = sender.IsTextTrimmed ? Visibility.Visible : Visibility.Collapsed;
        }
    }

    private void OnGoToBrowseClick(object sender, RoutedEventArgs e) => App.MainWindow.Navigate("browse");

    private void OnMoreClick(object sender, RoutedEventArgs e)
    {
        var expanded = DescriptionText.MaxLines == 0;
        DescriptionText.MaxLines = expanded ? 6 : 0;
        MoreButton.Content = expanded ? "More" : "Less";
    }

    // Add: straight into the default folder when one is set (Settings › Library), otherwise ask (M9).
    private async void OnAddClick(object sender, RoutedEventArgs e)
    {
        if (await ViewModel.GetDefaultFolderAsync() is { } folder)
        {
            await ViewModel.AddToLibraryAsync([folder]);
            return;
        }
        if (await PickFoldersAsync("Add to library", "Add") is { } ids)
        {
            await ViewModel.AddToLibraryAsync(ids);
        }
    }

    private async void OnEditFoldersClick(object sender, RoutedEventArgs e)
    {
        if (await PickFoldersAsync("Folders", "Save") is { } ids)
        {
            await ViewModel.SetFoldersAsync(ids);
        }
    }

    private async void OnRemoveClick(object sender, RoutedEventArgs e)
    {
        var dialog = new ContentDialog
        {
            XamlRoot = XamlRoot,
            Title = $"Remove “{ViewModel.Title}” from your library?",
            Content = "It leaves every folder. History and your tracker are not changed.",
            PrimaryButtonText = "Remove",
            CloseButtonText = "Cancel",
            DefaultButton = ContentDialogButton.Close,
            RequestedTheme = ActualTheme,
        };
        if (await dialog.ShowAsync() == ContentDialogResult.Primary)
        {
            await ViewModel.RemoveFromLibraryAsync();
        }
    }

    /// <summary>M9: tick the folders (tracker status folders and custom folders). Null when cancelled.</summary>
    private async Task<IReadOnlyList<long>?> PickFoldersAsync(string title, string action)
    {
        var choices = await ViewModel.GetFolderChoicesAsync();
        var panel = new StackPanel { Spacing = 2, MinWidth = 300 };
        panel.Children.Add(new TextBlock
        {
            Text = "Choose one or more folders. A title can also be in no folder; it still shows under All.",
            Style = (Style)Application.Current.Resources["SecondaryBodyTextStyle"],
            TextWrapping = TextWrapping.Wrap,
            Margin = new Thickness(0, 0, 0, 8),
        });
        var boxes = new List<(CheckBox Box, FolderChoiceViewModel Choice)>();
        var list = new StackPanel { Spacing = 2 };
        void AddBox(FolderChoiceViewModel choice)
        {
            var box = new CheckBox { Content = choice.Name, IsChecked = choice.IsSelected };
            AutomationProperties.SetAutomationId(box, $"PickFolder_{choice.Id}");
            AutomationProperties.SetName(box, $"{choice.Name}, {choice.Kind}");
            boxes.Add((box, choice));
            list.Children.Add(box);
        }
        foreach (var choice in choices)
        {
            AddBox(choice);
        }
        panel.Children.Add(list);

        // U13: make a folder right here, ticked, instead of leaving for Settings › Library.
        var newRow = new Grid { ColumnSpacing = 8, Margin = new Thickness(0, 8, 0, 0) };
        newRow.ColumnDefinitions.Add(new ColumnDefinition());
        newRow.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var nameBox = new TextBox { PlaceholderText = "New folder name" };
        AutomationProperties.SetName(nameBox, "New folder name");
        var create = new Button { Content = "Create" };
        var createError = new TextBlock { TextWrapping = TextWrapping.Wrap, Visibility = Visibility.Collapsed, Style = (Style)Application.Current.Resources["DangerBodyTextStyle"] };
        create.Click += async (_, _) =>
        {
            if (await ViewModel.CreateFolderAsync(nameBox.Text) is { } made)
            {
                AddBox(made);
                nameBox.Text = "";
                createError.Visibility = Visibility.Collapsed;
            }
            else
            {
                createError.Text = ViewModel.ErrorMessage ?? "";
                createError.Visibility = Visibility.Visible;
                ViewModel.ErrorMessage = null; // shown here, not on the page behind the dialog
            }
        };
        Grid.SetColumn(create, 1);
        newRow.Children.Add(nameBox);
        newRow.Children.Add(create);
        panel.Children.Add(newRow);
        panel.Children.Add(createError);
        var dialog = new ContentDialog
        {
            XamlRoot = XamlRoot,
            Title = title,
            Content = new ScrollViewer { Content = panel, MaxHeight = 420 },
            PrimaryButtonText = action,
            CloseButtonText = "Cancel",
            DefaultButton = ContentDialogButton.Primary,
            RequestedTheme = ActualTheme,
        };
        AutomationProperties.SetAutomationId(dialog, "FolderPicker");
        if (await dialog.ShowAsync() != ContentDialogResult.Primary)
        {
            return null;
        }
        return boxes.Where(b => b.Box.IsChecked == true).Select(b => b.Choice.Id).ToList();
    }

    private async void OnOpenInBrowserClick(object sender, RoutedEventArgs e)
    {
        if (ViewModel.Url is { } url && Uri.TryCreate(url, UriKind.Absolute, out var uri))
        {
            await Windows.System.Launcher.LaunchUriAsync(uri);
        }
    }

    private void OnChapterClick(object sender, ItemClickEventArgs e) => ReaderInfo.IsOpen = true;
}
