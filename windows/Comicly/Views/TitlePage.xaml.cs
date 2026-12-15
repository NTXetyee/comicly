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

    protected override void OnNavigatedFrom(NavigationEventArgs e)
    {
        base.OnNavigatedFrom(e);
        ViewModel.Dispose();
    }

    // Downloads (M3/M4) -------------------------------------------------------------------------

    private async void OnDownloadUnreadClick(object sender, RoutedEventArgs e) => await ViewModel.DownloadUnreadAsync();

    private async void OnDownloadAllClick(object sender, RoutedEventArgs e) => await ViewModel.DownloadAllAsync();

    private async void OnDeleteAllDownloadsClick(object sender, RoutedEventArgs e)
    {
        var count = ViewModel.DownloadedCount;
        if (count == 0)
        {
            return;
        }
        var dialog = new ContentDialog
        {
            XamlRoot = XamlRoot,
            Title = count == 1 ? "Delete 1 downloaded chapter?" : $"Delete {count} downloaded chapters?",
            Content = "They are removed from this PC. You can download them again.",
            PrimaryButtonText = "Delete",
            CloseButtonText = "Cancel",
            DefaultButton = ContentDialogButton.Close,
            RequestedTheme = ActualTheme,
        };
        if (await dialog.ShowAsync() == ContentDialogResult.Primary)
        {
            await ViewModel.DeleteDownloadsAsync(ViewModel.Chapters.ToList());
        }
    }

    private async void OnDownloadChapterClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: ChapterRow row })
        {
            await ViewModel.DownloadAsync([row]);
        }
    }

    private async void OnDeleteChapterDownloadClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: ChapterRow row })
        {
            await ViewModel.DeleteDownloadsAsync([row]);
        }
    }

    // W6/W7: the chevron shows only while the text is cut off, or while it is expanded (to fold it again).
    private void OnClampedTextTrimmedChanged(TextBlock sender, IsTextTrimmedChangedEventArgs args)
    {
        var toggle = ToggleFor(sender);
        if (sender.MaxLines != 0)
        {
            toggle.Visibility = sender.IsTextTrimmed ? Visibility.Visible : Visibility.Collapsed;
        }
    }

    private Button ToggleFor(TextBlock text) => ReferenceEquals(text, DescriptionText) ? DescriptionToggle : TagsToggle;

    private void OnExpandToggleClick(object sender, RoutedEventArgs e)
    {
        var button = (Button)sender;
        var text = (TextBlock)button.Tag;
        var collapsedLines = ReferenceEquals(text, DescriptionText) ? 6 : 1;
        var expand = text.MaxLines != 0;
        text.MaxLines = expand ? 0 : collapsedLines;
        ((FontIcon)button.Content).Glyph = expand ? "\uE70E" : "\uE70D";
        var what = ReferenceEquals(text, DescriptionText) ? "description" : "tags";
        AutomationProperties.SetName(button, expand ? $"Show less of the {what}" : ReferenceEquals(text, DescriptionText) ? "Show full description" : "Show all tags");
    }

    private void OnGoToBrowseClick(object sender, RoutedEventArgs e) => App.MainWindow.Navigate("browse");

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
            Content = "It leaves every folder and, once a tracker is connected, your tracker list too. History stays.",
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

    // Opens the chapter on its saved page; previous / next come from the core.
    private void OnChapterClick(object sender, ItemClickEventArgs e)
    {
        if (e.ClickedItem is ChapterRow row && !ViewModel.SourceMissing)
        {
            App.MainWindow.NavigateSub(typeof(ReaderPage), ViewModel.ReaderFor(row));
        }
    }

    private void OnResumeClick(object sender, RoutedEventArgs e)
    {
        if (ViewModel.ReaderForResume() is { } reader && !ViewModel.SourceMissing)
        {
            App.MainWindow.NavigateSub(typeof(ReaderPage), reader);
        }
    }

    private async void OnMarkReadClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: ChapterRow row })
        {
            await ViewModel.SetReadAsync([row], true);
        }
    }

    private async void OnMarkUnreadClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: ChapterRow row })
        {
            await ViewModel.SetReadAsync([row], false);
        }
    }

    private async void OnMarkPreviousReadClick(object sender, RoutedEventArgs e)
    {
        if (sender is FrameworkElement { Tag: ChapterRow row })
        {
            await ViewModel.MarkPreviousReadAsync(row);
        }
    }
}
