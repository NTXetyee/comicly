using Comicly.Core;
using Comicly.ViewModels;
using Comicly.ViewModels.Models;
using Xunit;

namespace Comicly.Tests;

/// <summary>M3 slice 4: Sync center wording, tracker badges, the tracking sheet's pickers.</summary>
public sealed class TrackingTests
{
    private static SyncLogItem Log(SyncLogKind kind, string value, string? previous = null, bool canUndo = true, bool undone = false, Tracker tracker = Tracker.AniList) =>
        new(1, DateTimeOffset.Now.AddMinutes(-14).ToUnixTimeSeconds(), tracker, 5, 9, "Ashen Crown", kind, value, previous, canUndo, undone);

    [Fact]
    public void Sync_log_rows_read_like_the_design()
    {
        var now = DateTime.Now;
        var sent = new SyncLogRow(Log(SyncLogKind.ProgressSent, "97", "95"), now);
        Assert.Equal("Ashen Crown → Ch. 97", sent.Title);
        Assert.Equal("Sent to AniList · AniList had 95 · 14 min ago", sent.Detail);
        Assert.True(sent.CanUndo);

        var lowered = new SyncLogRow(Log(SyncLogKind.ProgressSent, "40", "97"), now);
        Assert.StartsWith("Sent to AniList · lowered from 97", lowered.Detail);

        var status = new SyncLogRow(Log(SyncLogKind.StatusPulled, "PAUSED", "CURRENT"), now);
        Assert.Equal("Ashen Crown → On Hold", status.Title);
        Assert.StartsWith("Changed on AniList · was Reading", status.Detail);

        var added = new SyncLogRow(Log(SyncLogKind.Added, "planning", canUndo: false), now);
        Assert.Equal("Ashen Crown added", added.Title);
        Assert.StartsWith("From AniList · Plan to Read", added.Detail);

        var undone = new SyncLogRow(Log(SyncLogKind.Created, "PLANNING", canUndo: false, undone: true), now);
        Assert.Equal("Ashen Crown added to AniList", undone.Title);
        Assert.EndsWith("undone", undone.Detail);
        Assert.False(undone.CanUndo);
    }

    [Fact]
    public void Tracker_badge_shows_removed_always_and_untracked_only_when_signed_in()
    {
        var settings = ShellViewModel.Defaults with { BadgeTrackerStatus = true };
        LibraryEntry Entry(bool tracked, bool removed) => new(1, "Ashen Crown", null, "s", "k", 0, 0, tracked, removed);

        Assert.Equal(LibraryCard.RemovedFlag, new LibraryCard(Entry(true, true), settings).TrackerFlag);
        Assert.Null(new LibraryCard(Entry(false, false), settings).TrackerFlag);
        Assert.Equal(LibraryCard.NotTrackedFlag, new LibraryCard(Entry(false, false), settings, SignedIn: true).TrackerFlag);
        Assert.Null(new LibraryCard(Entry(true, false), settings, SignedIn: true).TrackerFlag);
        Assert.Null(new LibraryCard(Entry(false, false), settings with { BadgeTrackerStatus = false }, SignedIn: true).TrackerFlag);
        Assert.Contains("Not on your tracker", new LibraryCard(Entry(false, false), settings, SignedIn: true).AutomationName);
    }

    [Fact]
    public void Settings_tracker_card_shows_the_account_when_signed_in()
    {
        var account = new TrackerAccount(Tracker.AniList, 1, "NTXetyee", null, null);
        Assert.Equal(("AniList", "Preferred tracker · Signed in as NTXetyee · Synced at 13:45. Everything matches.", (string?)null),
            SettingsCatalog.TrackerCard(account, "Synced at 13:45. Everything matches."));
        Assert.Equal("Preferred tracker · Signed in as NTXetyee", SettingsCatalog.TrackerCard(account, "").Description);
        Assert.Equal("Preferred tracker · NTXetyee · the sign-in stopped working: sign in again",
            SettingsCatalog.TrackerCard(account, "Last sync didn't finish: Sign in to AniList again").Description);
        Assert.Equal(("Preferred tracker", "AniList · not connected", (string?)"Connect"), SettingsCatalog.TrackerCard(null, ""));
    }

    private static ChapterRow Row(int n, bool read = false, bool downloaded = false, uint page = 0) =>
        new(new Chapter($"c{n}", null, n, null, null, [], null, null, null, false),
            read || page > 0 ? new ChapterProgress($"c{n}", read, page, 10, 0) : null)
        { IsDownloaded = downloaded };

    [Fact]
    public void Chapter_actions_show_only_what_changes_something()
    {
        // W5.6: unread, not downloaded: no Mark unread, no Delete download.
        Assert.Equal(new ChapterActions(Download: true, DeleteDownload: false, MarkRead: true, MarkUnread: false),
            ChapterActions.For([Row(1), Row(2)]));
        // Read and downloaded: no Download, no Mark read.
        Assert.Equal(new ChapterActions(Download: false, DeleteDownload: true, MarkRead: false, MarkUnread: true),
            ChapterActions.For([Row(1, read: true, downloaded: true)]));
        // Started counts for Mark unread (it clears the page); a mix offers both.
        Assert.True(ChapterActions.For([Row(1, page: 3)]).MarkUnread);
        Assert.Equal(new ChapterActions(true, true, true, true),
            ChapterActions.For([Row(1, read: true, downloaded: true), Row(2)]));
    }

    [Fact]
    public void Download_upscaled_shows_only_when_the_device_can_and_it_changes_something()
    {
        // M4: never on a device that can't upscale.
        Assert.False(ChapterActions.For([Row(1)]).DownloadUpscaled);
        Assert.True(ChapterActions.For([Row(1)], canUpscale: true).DownloadUpscaled);
        // A plain download can still be upscaled; an upscaled one or one queued to be can't.
        Assert.True(ChapterActions.For([Row(1, downloaded: true)], canUpscale: true).DownloadUpscaled);
        var upscaled = Row(1, downloaded: true) with { UpscaledScale = 2 };
        var queued = Row(2) with { QueueState = DownloadState.Queued, QueueUpscale = 2 };
        Assert.False(ChapterActions.For([upscaled, queued], canUpscale: true).DownloadUpscaled);
        Assert.Equal(("Upscaled 2×", ""), (upscaled.UpscaledText, upscaled.UpscaledSeparator)); // no date or group to follow
        Assert.Equal("Downloaded, upscaled 2×", upscaled.DownloadText);
        Assert.Equal("Downloaded, waiting to upscale",
            (Row(3, downloaded: true) with { QueueState = DownloadState.WaitingToUpscale }).DownloadText);
        Assert.Equal("", Row(4).UpscaledText);
    }

    [Fact]
    public void Mark_as_completed_shows_at_a_finished_series_end()
    {
        List<ChapterRow> chapters = [Row(3), Row(2, read: true), Row(1, read: true)];
        // W5.4: completed series, Continue at the last chapter.
        Assert.True(TitleViewModel.Offers(true, chapters, "c3", MangaStatus.Completed, false));
        // Ongoing: the newest chapter isn't the end.
        Assert.False(TitleViewModel.Offers(true, chapters, "c3", MangaStatus.Ongoing, false));
        // Continue elsewhere, or not in the library: no.
        Assert.False(TitleViewModel.Offers(true, chapters, "c2", MangaStatus.Completed, false));
        Assert.False(TitleViewModel.Offers(false, chapters, "c3", MangaStatus.Completed, false));
        // All read: offered until it's in Completed, whatever the source says.
        List<ChapterRow> done = [Row(3, read: true), Row(2, read: true)];
        Assert.True(TitleViewModel.Offers(true, done, "c3", MangaStatus.Ongoing, false));
        Assert.False(TitleViewModel.Offers(true, done, "c3", MangaStatus.Completed, true));
    }

    [Fact]
    public void Track_statuses_start_with_automatic()
    {
        var vm = new TrackingSheetViewModel(null!, 1, "Ashen Crown");
        Assert.Equal("Automatic", vm.TrackStatuses[0].Name);
        Assert.Null(vm.TrackStatuses[0].Status);
        Assert.Equal(["Reading", "Plan to Read", "Completed", "On Hold", "Dropped", "Rereading"], vm.Statuses.Select(s => s.Name));
    }

    [Fact]
    public void Other_tracker_rows_offer_connect_track_or_edit()
    {
        ManualTracker Info(bool connected, ManualEntry? entry, uint behind) =>
            new(Tracker.MyAnimeList, connected, connected ? "ntx" : null, entry, 97, behind, 10, true);
        var entry = new ManualEntry("2", "Ashen Crown", null, TrackerStatus.Reading, 90, 8, 0, 0);

        var off = OtherTrackerRow.From(Info(false, null, 0));
        Assert.Equal(("MyAnimeList", "Not connected", OtherTrackerAction.Connect), (off.Name, off.State, off.Action));
        Assert.Equal(OtherTrackerAction.Track, OtherTrackerRow.From(Info(true, null, 0)).Action);

        var tracked = OtherTrackerRow.From(Info(true, entry, 7));
        Assert.Equal(("Manual · Reading · Ch. 90", "Edit", "7 chapters behind your progress"), (tracked.State, tracked.ActionText, tracked.Behind));
        Assert.Contains("7 chapters behind", tracked.AutomationName);
        Assert.False(OtherTrackerRow.From(Info(true, entry, 0)).HasBehind);
    }

    [Fact]
    public void Tracking_tile_tip_says_to_add_the_title_first_only_outside_the_library()
    {
        Assert.Equal("Add to library first", TitleViewModel.TrackingTip(inLibrary: false));
        Assert.Equal("Tracking", TitleViewModel.TrackingTip(inLibrary: true));
    }

    [Fact]
    public void Kitsu_is_a_manual_tracker_with_half_point_scores()
    {
        var info = new ManualTracker(Tracker.Kitsu, false, null, null, 3, 0, 10, true);
        var row = OtherTrackerRow.From(info);
        Assert.Equal(("Kitsu", OtherTrackerAction.Connect), (row.Name, row.Action));
        Assert.Equal(0.5, new ManualTrackerViewModel(null!, 1, "Ashen Crown", info).ScoreStep);
        Assert.Equal(1, new ManualTrackerViewModel(null!, 1, "Ashen Crown", info with { Tracker = Tracker.MyAnimeList }).ScoreStep);
    }

    [Fact]
    public void MangaUpdates_signs_in_with_a_username_and_offers_no_rereading()
    {
        var info = new ManualTracker(Tracker.MangaUpdates, true, "ntx", null, 3, 0, 10, true);
        var row = OtherTrackerRow.From(info);
        Assert.Equal(("MangaUpdates", OtherTrackerAction.Track), (row.Name, row.Action));
        Assert.Equal(("MangaUpdates", "Username"), (TrackingViewModel.PasswordSignIn(Tracker.MangaUpdates).Name, TrackingViewModel.PasswordSignIn(Tracker.MangaUpdates).UserHeader));
        Assert.Equal("Email", TrackingViewModel.PasswordSignIn(Tracker.Kitsu).UserHeader);
        var vm = new ManualTrackerViewModel(null!, 1, "Ashen Crown", info);
        Assert.DoesNotContain(vm.Statuses, c => c.Status == TrackerStatus.Rereading);
        Assert.Equal(1, vm.ScoreStep);
        Assert.Contains(ManualTrackerViewModel.StatusesFor(Tracker.Kitsu), c => c.Status == TrackerStatus.Rereading);
    }

    [Fact]
    public void MangaDex_keeps_status_and_score_but_no_chapters()
    {
        var entry = new ManualEntry("a1c7", "Ashen Crown", null, TrackerStatus.Reading, 0, 8, 0, 0);
        var info = new ManualTracker(Tracker.MangaDex, true, "ntx", entry, 12, 0, 10, false);
        var row = OtherTrackerRow.From(info);
        Assert.Equal(("MangaDex", "Manual · Reading", OtherTrackerAction.Edit), (row.Name, row.State, row.Action));
        var vm = new ManualTrackerViewModel(null!, 1, "Ashen Crown", info);
        Assert.False(vm.HasProgress);
        Assert.False(vm.UseLocalVisible);
        Assert.Equal(("MangaDex", "Client ID"), (TrackingViewModel.PasswordSignIn(Tracker.MangaDex).Name, TrackingViewModel.ClientSignIn.IdHeader));
        // MangaBaka: a web sign-in like MyAnimeList, edited by hand.
        Assert.Equal("MangaBaka", TrackerNames.Name(Tracker.MangaBaka));
        Assert.Contains("MangaBaka", OnboardingTracker.OthersText);
        var found = new ManualSearchResult(Tracker.MangaDex, "a1c7", "Ashen Crown", [], null, "MANHWA", 0, 2020, "", TrackerStatus.Reading, 0, 8);
        Assert.Equal("Manhwa · 2020 · on your list: Reading", new ManualResultRow(found).Detail);
    }

    [Fact]
    public void Manual_results_describe_format_and_list_state()
    {
        var r = new ManualSearchResult(Tracker.MyAnimeList, "2", "Berserk", [], null, "LIGHT_NOVEL", 0, 1989, "", TrackerStatus.OnHold, 300, 9);
        Assert.Equal("Light novel · 1989 · on your list: On Hold, Ch. 300", new ManualResultRow(r).Detail);
    }

    [Fact]
    public void Search_results_describe_format_year_chapters_and_list_state()
    {
        var r = new TrackerSearchResult(Tracker.AniList, 5, "Ashen Crown", [], null, "MANGA", 112, 2022, "RELEASING", TrackerStatus.Reading, 90, 77);
        Assert.Equal("Manga · 2022 · 112 ch. · on your list: Reading, Ch. 90", new TrackerResultRow(r).Detail);
    }

    [Fact]
    public void Sync_log_rows_name_the_tracker_they_belong_to()
    {
        var item = Log(SyncLogKind.ProgressSent, "12", "10", tracker: Tracker.MyAnimeList);
        Assert.StartsWith("Sent to MyAnimeList · MyAnimeList had 10", new SyncLogRow(item, DateTime.Now).Detail);
        var created = Log(SyncLogKind.Created, "CURRENT", tracker: Tracker.Kitsu);
        Assert.Equal("Ashen Crown added to Kitsu", new SyncLogRow(created, DateTime.Now).Title);
    }

    [Fact]
    public void Switching_the_preferred_tracker_reads_like_T13()
    {
        var (title, text, button) = TrackingViewModel.SwitchText(Tracker.AniList, Tracker.MyAnimeList);
        Assert.Equal("Make MyAnimeList your preferred tracker?", title);
        Assert.StartsWith("Comicly will pull your MyAnimeList lists into your library", text);
        Assert.Contains("AniList stays connected, but only updates when you edit it by hand.", text);
        Assert.Equal("Switch to MyAnimeList", button);
        Assert.Equal("Kitsu, Not connected · you'll sign in first", new PreferredChoice(Tracker.Kitsu, "Kitsu", false, false).AutomationName);
        Assert.Equal("Preferred now", new PreferredChoice(Tracker.AniList, "AniList", true, true).State);
    }

    [Fact]
    public void The_preferred_tracker_starts_as_AniList_and_needs_a_sign_in_to_change() => UiThread.Run(async core =>
    {
        Assert.Equal(Tracker.AniList, core.Preferred);
        Assert.Equal(new[] { Tracker.AniList, Tracker.MyAnimeList, Tracker.Kitsu, Tracker.MangaUpdates }, core.PreferredChoices);
        await Assert.ThrowsAsync<CoreFailure>(() => core.SetPreferredTrackerAsync(Tracker.MyAnimeList));
        await Assert.ThrowsAsync<CoreFailure>(() => core.SetPreferredTrackerAsync(Tracker.MangaDex));
        Assert.Equal(Tracker.AniList, core.Preferred);
        // AniList isn't among the trackers edited by hand while it's preferred.
        var vm = new TrackingViewModel(core);
        await vm.LoadAsync();
        Assert.Equal("AniList", vm.PreferredName);
        Assert.False(vm.ShowAniListCard);
        Assert.True(vm.ShowMalCard);
        Assert.Contains("Your AniList list comes in on every sync", vm.PreferredInfo);
    });

    [Fact]
    public void Sync_progress_counts_come_from_the_core() => UiThread.Run(async core =>
    {
        using var vm = new SyncProgressViewModel(core, new TrackerSync(core), core.Preferred);
        Assert.Equal("Bringing in your AniList", vm.Title);
        await vm.StartAsync(pull: false);
        var o = vm.Overview!;
        Assert.Equal((0u, 0u, false), (o.Total, o.Linked, o.Pulled));
        Assert.Equal(6u, o.Folders);
        Assert.Equal("6", vm.FoldersText);
        Assert.Equal(0, vm.Fraction);
        Assert.False(vm.IsFinished);
        Assert.Equal("Continue in the background", vm.CloseText);
        Assert.Contains("0 linked", vm.MatchAutomationName);
    });
}
