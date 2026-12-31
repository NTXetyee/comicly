using System.Globalization;
using CommunityToolkit.Mvvm.ComponentModel;
using Comicly.Core;
using Comicly.ViewModels.Models;
using Comicly.ViewModels.Services;

namespace Comicly.ViewModels;

/// <summary>A tracker that can be the preferred one, for the T13 picker.</summary>
public sealed record PreferredChoice(Tracker Tracker, string Name, bool Connected, bool Current)
{
    public string State => Current ? L.T("Preferred now") : Connected ? L.T("Connected") : L.T("Not connected · you'll sign in first");
    public string AutomationName => $"{Name}, {State}";
    public override string ToString() => AutomationName;
}

/// <summary>
/// T7 Settings › Tracking: the preferred tracker (any of AniList, MyAnimeList, Kitsu,
/// MangaUpdates, MangaBaka; T13 switches it), its sync, list and backups, and the trackers edited by hand.
/// </summary>
public sealed partial class TrackingViewModel(CoreHost core) : CoreViewModel(core)
{
    public const Tracker AniList = Tracker.AniList;

    /// <summary>The tracker that syncs both ways.</summary>
    public Tracker Preferred => Core.Preferred;

    public string PreferredName => TrackerNames.Name(Preferred);

    /// <summary>The preferred tracker's account.</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(IsConnected), nameof(IsDisconnected), nameof(AccountText), nameof(ExpiryText))]
    public partial TrackerAccount? Account { get; private set; }

    public bool IsConnected => Account is not null;
    public bool IsDisconnected => Account is null;

    public string AccountText => Account is { } a ? L.F($"Signed in as {a.Name} · syncs both ways") : L.T("Not connected");

    public string ExpiryText => Account?.ExpiresAt is { } at
        ? L.F($"Sign-in valid until {DateTimeOffset.FromUnixTimeSeconds(at).LocalDateTime.ToString("d", CultureInfo.CurrentCulture)}")
        : "";

    /// <summary>"142 titles on your AniList" after a successful read, else empty.</summary>
    [ObservableProperty]
    public partial string ListText { get; private set; } = "";

    /// <summary>The build has no AniList client id (sign-in can't start).</summary>
    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(SignInAvailable))]
    public partial bool SignInUnavailable { get; private set; }

    public bool SignInAvailable => !SignInUnavailable;

    /// <summary>The settings' explanation of the preferred tracker.</summary>
    public string PreferredInfo =>
        L.F($"Your {PreferredName} list comes in on every sync. Titles join your library once they're linked to a source (Link titles). ")
        + L.F($"For linked titles, chapters you read, moves between tracker folders and removing them go back to {PreferredName}. ")
        + L.T("Your list is saved to the backup folder before every sync. The other trackers are edited by hand on a title's tracking sheet.");

    public async Task LoadAsync()
    {
        await Attempt(async () =>
        {
            Account = await Core.GetTrackerAccountAsync(Preferred);
            AniListAccount = await Core.GetTrackerAccountAsync(AniList);
        }, busy: false);
        // MyAnimeList's sign-in URL starts a PKCE sign-in, so only AniList's is asked for here.
        try
        {
            Core.TrackerSignInUrl(AniList);
            SignInUnavailable = false;
        }
        catch (CoreException)
        {
            SignInUnavailable = true;
        }
        NotifyPreferred();
    }

    /// <summary>Everything that depends on which tracker is preferred.</summary>
    public void NotifyPreferred()
    {
        foreach (var name in new[]
        {
            nameof(Preferred), nameof(PreferredName), nameof(PreferredInfo), nameof(ShowAniListCard), nameof(ShowMalCard),
            nameof(ShowKitsuCard), nameof(ShowMangaUpdatesCard), nameof(ShowMangaBakaCard), nameof(BackUpText), nameof(SignInUnavailableText),
        })
        {
            OnPropertyChanged(name);
        }
    }

    /// <summary>Finishes the AniList sign-in; returns the token to store.</summary>
    public async Task<string?> CompleteSignInAsync(string callbackUrl)
    {
        string? token = null;
        await Attempt(async () =>
        {
            var result = await Core.TrackerSignInAsync(AniList, callbackUrl);
            AniListAccount = result.Account;
            if (Preferred == AniList)
            {
                Account = result.Account;
            }
            token = result.Token;
        });
        if (token is not null && Preferred == AniList)
        {
            await CountListAsync();
        }
        return token;
    }

    /// <summary>
    /// The list as the last sync stored it, so this count and the link counts never disagree
    /// (they did: one read the live list, the other the last sync).
    /// </summary>
    public Task CountListAsync() => RefreshSyncInfoAsync();

    public Task<string> ExportAsync() => Core.TrackerExportAsync(Preferred);

    public string BackUpText => L.F($"Saves your whole {PreferredName} manga list as a file on this PC.");

    public string SignInUnavailableText => SignInUnavailable && Preferred == AniList
        ? L.T("AniList sign-in isn't set up in this build yet (it needs Comicly's AniList client id).")
        : "";

    /// <summary>"12 AniList titles need a source" for the Link titles row.</summary>
    [ObservableProperty]
    public partial string LinkText { get; private set; } = "";

    /// <summary>"Nothing waiting" / "2 changes waiting: …" for the queue row.</summary>
    [ObservableProperty]
    public partial string QueueText { get; private set; } = "";

    public async Task RefreshSyncInfoAsync()
    {
        var tracker = Preferred;
        var name = TrackerNames.Name(tracker);
        await Attempt(async () =>
        {
            var titles = await Core.GetTrackedTitlesAsync(tracker);
            var unlinked = titles.Count(t => t.TitleId is null && !t.Removed);
            var removed = titles.Count(t => t.Removed);
            var listed = titles.Length - removed;
            ListText = listed == 1 ? L.F($"1 title on your {name}") : L.F($"{listed} titles on your {name}");
            LinkText = (unlinked, removed) switch
            {
                (0, 0) when titles.Length == 0 => L.F($"Nothing on your {name} list yet"),
                (0, 0) => L.F($"Every {name} title has a source"),
                (_, 0) => unlinked == 1 ? L.F($"1 {name} title needs a source") : L.F($"{unlinked} {name} titles need a source"),
                (0, _) => removed == 1 ? L.F($"1 title was removed on {name}") : L.F($"{removed} titles were removed on {name}"),
                _ => L.F($"{unlinked} need a source · {removed} removed on {name}"),
            };
            var queue = await Core.GetSyncQueueAsync(tracker);
            QueueText = queue.Length switch
            {
                0 => L.T("Nothing waiting"),
                var n => (n == 1 ? L.T("1 change waiting") : L.F($"{n} changes waiting"))
                    + (queue.FirstOrDefault(q => q.Error is not null)?.Error is { } why ? $": {L.Core(why)}" : ""),
            };
        }, busy: false);
    }

    public async Task<uint> SendNowAsync()
    {
        uint sent = 0;
        await Attempt(async () => sent = await Core.TrackerSendNowAsync(Preferred));
        await RefreshSyncInfoAsync();
        return sent;
    }

    /// <summary>Signs out of the preferred tracker.</summary>
    public async Task SignOutAsync()
    {
        var tracker = Preferred;
        await Attempt(() => Core.TrackerSignOutAsync(tracker), busy: false);
        Account = null;
        ListText = "";
        await ReloadAccountAsync(tracker);
    }

    private async Task ReloadAccountAsync(Tracker tracker)
    {
        switch (tracker)
        {
            case Tracker.AniList: await LoadAniListAsync(); break;
            case Tracker.MyAnimeList: await LoadMalAsync(); break;
            case Tracker.Kitsu: await LoadKitsuAsync(); break;
            case Tracker.MangaUpdates: await LoadMangaUpdatesAsync(); break;
            case Tracker.MangaBaka: await LoadMangaBakaAsync(); break;
        }
    }

    // T13: changing the preferred tracker. ----------------------------------------------------

    public async Task<IReadOnlyList<PreferredChoice>> ChoicesAsync()
    {
        var list = new List<PreferredChoice>();
        var current = Preferred;
        foreach (var t in Core.PreferredChoices)
        {
            var connected = false;
            await Attempt(async () => connected = await Core.GetTrackerAccountAsync(t) is not null, busy: false);
            list.Add(new PreferredChoice(t, TrackerNames.Name(t), connected, t == current));
        }
        return list;
    }

    /// <summary>T13's confirmation: title, text and button.</summary>
    public static (string Title, string Text, string Button) SwitchText(Tracker from, Tracker to, bool fromConnected = true)
    {
        var (old, name) = (TrackerNames.Name(from), TrackerNames.Name(to));
        return (L.F($"Make {name} your preferred tracker?"),
            L.F($"Comicly will pull your {name} lists into your library and send your reading there from now on. ")
            + (fromConnected
                ? L.F($"{old} stays connected, but only updates when you edit it by hand. Nothing is deleted on either tracker.")
                : L.T("Nothing is deleted on either tracker.")),
            L.F($"Switch to {name}"));
    }

    /// <summary>Switches; true when it did. Then the page runs the first sync with its progress.</summary>
    public async Task<bool> SwitchAsync(Tracker tracker)
    {
        var ok = await Attempt(() => Core.SetPreferredTrackerAsync(tracker)) is null;
        if (ok)
        {
            ListText = "";
            LinkText = "";
            QueueText = "";
            await LoadAsync();
            await LoadMalAsync();
            await LoadKitsuAsync();
            await LoadMangaUpdatesAsync();
            await LoadMangaBakaAsync();
        }
        return ok;
    }

    // AniList when it isn't the preferred tracker: edited by hand like the others. ------------

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(AniListConnected), nameof(AniListDisconnected), nameof(AniListText))]
    public partial TrackerAccount? AniListAccount { get; private set; }

    public bool AniListConnected => AniListAccount is not null;
    public bool AniListDisconnected => AniListAccount is null;

    public string AniListText => AniListAccount is { } a
        ? L.F($"Signed in as {a.Name} · edit it on a title's tracking sheet")
        : L.T("Not connected · track titles by hand from their tracking sheet");

    public async Task LoadAniListAsync()
    {
        await Attempt(async () => AniListAccount = await Core.GetTrackerAccountAsync(AniList), busy: false);
        if (Preferred == AniList)
        {
            Account = AniListAccount;
        }
    }

    public async Task SignOutAniListAsync()
    {
        await Attempt(() => Core.TrackerSignOutAsync(AniList), busy: false);
        AniListAccount = null;
    }

    public bool ShowAniListCard => Preferred != Tracker.AniList;
    public bool ShowMalCard => Preferred != Tracker.MyAnimeList;
    public bool ShowKitsuCard => Preferred != Tracker.Kitsu;
    public bool ShowMangaUpdatesCard => Preferred != Tracker.MangaUpdates;
    public bool ShowMangaBakaCard => Preferred != Tracker.MangaBaka;

    // MyAnimeList (M3 slice 5): edited by hand on the title page, so only an account here. ------

    public const Tracker Mal = Tracker.MyAnimeList;

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(MalConnected), nameof(MalDisconnected), nameof(MalText))]
    public partial TrackerAccount? MalAccount { get; private set; }

    public bool MalConnected => MalAccount is not null;
    public bool MalDisconnected => MalAccount is null;

    public string MalText => MalAccount is { } a
        ? L.F($"Signed in as {a.Name} · edit it on a title's tracking sheet")
        : L.T("Not connected · track titles by hand from their tracking sheet");

    public async Task LoadMalAsync()
    {
        await Attempt(async () => MalAccount = await Core.GetTrackerAccountAsync(Mal), busy: false);
        if (Preferred == Mal)
        {
            Account = MalAccount;
        }
    }

    /// <summary>Finishes the MyAnimeList sign-in; returns the token to store.</summary>
    public async Task<string?> CompleteMalSignInAsync(string callbackUrl)
    {
        string? token = null;
        await Attempt(async () =>
        {
            var result = await Core.TrackerSignInAsync(Mal, callbackUrl);
            MalAccount = result.Account;
            if (Preferred == Mal)
            {
                Account = result.Account;
            }
            token = result.Token;
        });
        return token;
    }

    public async Task SignOutMalAsync()
    {
        await Attempt(() => Core.TrackerSignOutAsync(Mal), busy: false);
        MalAccount = null;
    }

    // Kitsu: edited by hand too; signs in with email and password in a Comicly dialog. ---------

    public const Tracker Kitsu = Tracker.Kitsu;

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(KitsuConnected), nameof(KitsuDisconnected), nameof(KitsuText))]
    public partial TrackerAccount? KitsuAccount { get; private set; }

    public bool KitsuConnected => KitsuAccount is not null;
    public bool KitsuDisconnected => KitsuAccount is null;

    public string KitsuText => KitsuAccount is { } a
        ? L.F($"Signed in as {a.Name} · edit it on a title's tracking sheet")
        : L.T("Not connected · track titles by hand from their tracking sheet");

    public async Task LoadKitsuAsync()
    {
        await Attempt(async () => KitsuAccount = await Core.GetTrackerAccountAsync(Kitsu), busy: false);
        if (Preferred == Kitsu)
        {
            Account = KitsuAccount;
        }
    }

    public async Task SignOutKitsuAsync()
    {
        await Attempt(() => Core.TrackerSignOutAsync(Kitsu), busy: false);
        KitsuAccount = null;
    }

    // MangaUpdates: edited by hand; signs in with username and password in a Comicly dialog. --

    public const Tracker MangaUpdates = Tracker.MangaUpdates;

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(MangaUpdatesConnected), nameof(MangaUpdatesDisconnected), nameof(MangaUpdatesText))]
    public partial TrackerAccount? MangaUpdatesAccount { get; private set; }

    public bool MangaUpdatesConnected => MangaUpdatesAccount is not null;
    public bool MangaUpdatesDisconnected => MangaUpdatesAccount is null;

    public string MangaUpdatesText => MangaUpdatesAccount is { } a
        ? L.F($"Signed in as {a.Name} · edit it on a title's tracking sheet")
        : L.T("Not connected · track titles by hand from their tracking sheet");

    public async Task LoadMangaUpdatesAsync()
    {
        await Attempt(async () => MangaUpdatesAccount = await Core.GetTrackerAccountAsync(MangaUpdates), busy: false);
        if (Preferred == MangaUpdates)
        {
            Account = MangaUpdatesAccount;
        }
    }

    public async Task SignOutMangaUpdatesAsync()
    {
        await Attempt(() => Core.TrackerSignOutAsync(MangaUpdates), busy: false);
        MangaUpdatesAccount = null;
    }

    // MangaBaka: edited by hand when it isn't the preferred one; signs in on its own page. --------

    public const Tracker MangaBaka = Tracker.MangaBaka;

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(MangaBakaConnected), nameof(MangaBakaDisconnected), nameof(MangaBakaText))]
    public partial TrackerAccount? MangaBakaAccount { get; private set; }

    public bool MangaBakaConnected => MangaBakaAccount is not null;
    public bool MangaBakaDisconnected => MangaBakaAccount is null;

    public string MangaBakaText => MangaBakaAccount is { } a
        ? L.F($"Signed in as {a.Name} · edit it on a title's tracking sheet")
        : L.T("Not connected · track titles by hand from their tracking sheet");

    public async Task LoadMangaBakaAsync()
    {
        await Attempt(async () => MangaBakaAccount = await Core.GetTrackerAccountAsync(MangaBaka), busy: false);
        if (Preferred == MangaBaka)
        {
            Account = MangaBakaAccount;
        }
    }

    /// <summary>Finishes a web sign-in (MyAnimeList, MangaBaka); returns the token to store.</summary>
    public async Task<string?> CompleteWebSignInAsync(Tracker tracker, string callbackUrl)
    {
        if (tracker == Mal)
        {
            return await CompleteMalSignInAsync(callbackUrl);
        }
        string? token = null;
        await Attempt(async () =>
        {
            var result = await Core.TrackerSignInAsync(tracker, callbackUrl);
            MangaBakaAccount = result.Account;
            if (Preferred == tracker)
            {
                Account = result.Account;
            }
            token = result.Token;
        });
        return token;
    }

    public async Task SignOutMangaBakaAsync()
    {
        await Attempt(() => Core.TrackerSignOutAsync(MangaBaka), busy: false);
        MangaBakaAccount = null;
    }

    /// <summary>
    /// Signs in to a tracker that takes a password (Kitsu, MangaUpdates); returns the token to
    /// store. The password is not kept.
    /// </summary>
    public async Task<string?> SignInPasswordAsync(Tracker tracker, string user, string password)
    {
        string? token = null;
        await Attempt(async () =>
        {
            var result = await Core.TrackerSignInPasswordAsync(tracker, user, password);
            switch (tracker)
            {
                case Tracker.MangaUpdates: MangaUpdatesAccount = result.Account; break;
                default: KitsuAccount = result.Account; break;
            }
            if (tracker == Preferred)
            {
                Account = result.Account;
            }
            token = result.Token;
        });
        return token;
    }

    /// <summary>The password dialog's wording for each tracker that signs in with one.</summary>
    public static (string Name, string UserHeader, string UserHint) PasswordSignIn(Tracker tracker) => tracker switch
    {
        Tracker.MangaUpdates => ("MangaUpdates", L.T("Username"), L.T("Your MangaUpdates username")),
        _ => ("Kitsu", L.T("Email"), L.T("The email on your Kitsu account")),
    };
}

/// <summary>
/// Runs AniList syncs for the whole app (M3 slice 2): on start and when the window comes back
/// (the core skips a pull within 5 minutes), and on "Sync now". Keeps the last result for Settings.
/// </summary>
public sealed partial class TrackerSync : ObservableObject
{
    private readonly CoreHost core;
    private bool _running;

    public TrackerSync(CoreHost core)
    {
        this.core = core;
        core.TrackerMatching += (_, m) =>
        {
            IsMatching = m.Done < m.Total;
            var name = core.PreferredName;
            MatchingText = IsMatching
                ? L.F($"Finding sources for your {name} titles: {m.Done} of {m.Total} checked, {m.Linked} linked")
                : m.Linked == 1 ? L.F($"Found a source for 1 {name} title") : L.F($"Found sources for {m.Linked} {name} titles");
        };
        core.PreferredChanged += (_, _) =>
        {
            StatusText = "";
            SignInNeeded = null;
            LastSync = null;
            OnPropertyChanged(nameof(LineText));
        };
    }

    /// <summary>Progress of the automatic source search, or its last result.</summary>
    [ObservableProperty]
    public partial string MatchingText { get; private set; } = "";

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(CanSearch))]
    public partial bool IsMatching { get; private set; }

    public bool CanSearch => !IsMatching;

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(LineText))]
    public partial string StatusText { get; private set; } = "";

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(CanSync), nameof(LineText))]
    public partial bool IsSyncing { get; private set; }

    /// <summary>The library's sync line (L8).</summary>
    public string LineText => IsSyncing ? L.F($"{core.PreferredName} · Syncing…")
        : StatusText.Length > 0 ? $"{core.PreferredName} · {StatusText}" : L.F($"{core.PreferredName} · Sync center");

    /// <summary>When the last sync finished (the Sync center says how long ago).</summary>
    public DateTime? LastSync { get; private set; }

    public bool CanSync => !IsSyncing;

    /// <summary>"Sign in to AniList again", when the token stopped working.</summary>
    [ObservableProperty]
    public partial string? SignInNeeded { get; private set; }

    public async Task SyncAsync(bool force)
    {
        var tracker = core.Preferred;
        if (_running || await core.GetTrackerAccountAsync(tracker) is null)
        {
            return;
        }
        _running = true;
        IsSyncing = true;
        try
        {
            if (await core.TrackerSyncAsync(tracker, force) is { } r)
            {
                SignInNeeded = null;
                LastSync = DateTime.Now;
                StatusText = Describe(r, DateTime.Now, TrackerNames.Name(tracker));
            }
        }
        catch (CoreFailure e)
        {
            StatusText = L.F($"Last sync didn't finish: {e.Message}");
            SignInNeeded = e.SignInAgain ? e.Message : null;
        }
        finally
        {
            _running = false;
            IsSyncing = false;
        }
    }

    public static string Describe(TrackerSyncResult r, DateTime at, string tracker = "AniList")
    {
        var parts = new List<string>();
        if (r.Added > 0) parts.Add(L.F($"{r.Added} new"));
        if (r.Updated > 0) parts.Add(L.F($"{r.Updated} updated"));
        if (r.Sent > 0) parts.Add(L.F($"{r.Sent} sent"));
        if (r.Flagged > 0) parts.Add(L.F($"{r.Flagged} removed on {tracker}"));
        var head = L.F($"Synced at {at.ToString("t", CultureInfo.CurrentCulture)}");
        var text = parts.Count > 0 ? $"{head}: {string.Join(", ", parts)}" : L.F($"{head}. Everything matches.");
        if (r.Queued > 0)
        {
            text += r.QueueError is { } why ? L.F($" {r.Queued} waiting: {L.Core(why)}.") : L.F($" {r.Queued} waiting.");
        }
        return text;
    }
}

/// <summary>One AniList entry on the Link titles page.</summary>
public sealed class TrackedRow(TrackedTitle t)
{
    public TrackedTitle Item { get; } = t;
    public string Title => Item.Title;
    public string? CoverUrl => Item.CoverUrl;
    public bool IsLinked => Item.TitleId is not null;
    public string LinkName => L.F($"Link {Item.Title} to a source");
    public string KeepName => L.F($"Keep {Item.Title} and stop tracking it");
    public string RemoveName => L.F($"Remove {Item.Title} from the library");
    public string ChangeName => L.F($"Change the source of {Item.Title}");
    public string UnlinkName => L.F($"Unlink {Item.Title}");
    public string RemovedText => L.F($"No longer on your {TrackerNames.Name(Item.Tracker)}. Keep it here, or remove it from your library too.");
    public string Detail
    {
        get
        {
            var status = Item.Status switch
            {
                TrackerStatus.Reading => L.T("Reading"),
                TrackerStatus.Planning => L.T("Plan to Read"),
                TrackerStatus.Completed => L.T("Completed"),
                TrackerStatus.OnHold => L.T("On Hold"),
                TrackerStatus.Dropped => L.T("Dropped"),
                _ => L.T("Rereading"),
            };
            return Item.Progress > 0 ? L.F($"{status} · Ch. {Item.Progress}") : status;
        }
    }
}

/// <summary>A search result to link an AniList entry to.</summary>
public sealed class LinkCandidate(MangaSummary m, string sourceName)
{
    public MangaSummary Manga { get; } = m;
    public string Title => Manga.Title;
    public string SourceName { get; } = sourceName;
    public string AutomationName => $"{LanguageLabels.Spoken(Title, Manga.SourceId, Manga.Key)}, {SourceName}";
}

/// <summary>
/// Link titles (L9, M3 slice 2): AniList entries without a source, and entries removed on
/// AniList. Linking adds the title to the library in its status folder with AniList's progress.
/// Matching them automatically (design 3.4) comes next.
/// </summary>
public sealed partial class LinkTitlesViewModel(CoreHost core) : CoreViewModel(core)
{
    public string IntroText =>
        L.F($"After each sync Comicly searches your sources for your {Core.PreferredName} titles and links the clear matches by itself. ")
        + L.F($"The ones left here had no clear match: link them yourself and they join your library in their tracker folder, with {Core.PreferredName}'s progress. ")
        + L.T("Installing another source searches again.");

    public string RemovedHeader => L.F($"Removed on {Core.PreferredName}");

    public System.Collections.ObjectModel.ObservableCollection<TrackedRow> Unlinked { get; } = [];

    public System.Collections.ObjectModel.ObservableCollection<TrackedRow> Removed { get; } = [];

    /// <summary>Linked titles, so a wrong pick can be changed or undone without touching AniList.</summary>
    public System.Collections.ObjectModel.ObservableCollection<TrackedRow> Linked { get; } = [];

    [ObservableProperty]
    public partial bool HasLinked { get; private set; }

    public System.Collections.ObjectModel.ObservableCollection<LinkCandidate> Candidates { get; } = [];

    [ObservableProperty]
    [NotifyPropertyChangedFor(nameof(HasNothing))]
    public partial int UnlinkedCount { get; private set; }

    [ObservableProperty]
    public partial bool HasRemoved { get; private set; }

    public bool HasNothing => UnlinkedCount == 0 && !HasRemoved && !IsBusy;

    public async Task LoadAsync()
    {
        await Attempt(async () =>
        {
            var all = await Core.GetTrackedTitlesAsync(Core.Preferred);
            Unlinked.Clear();
            Removed.Clear();
            Linked.Clear();
            foreach (var t in all)
            {
                if (t.Removed)
                {
                    Removed.Add(new TrackedRow(t));
                }
                else if (t.TitleId is null)
                {
                    Unlinked.Add(new TrackedRow(t));
                }
                else
                {
                    Linked.Add(new TrackedRow(t));
                }
            }
            UnlinkedCount = Unlinked.Count;
            HasRemoved = Removed.Count > 0;
            HasLinked = Linked.Count > 0;
        });
        OnPropertyChanged(nameof(HasNothing));
    }

    /// <summary>Searches every installed source for the title; results arrive per source.</summary>
    public async Task SearchAsync(string query)
    {
        Candidates.Clear();
        if (string.IsNullOrWhiteSpace(query))
        {
            return;
        }
        await Attempt(() => Core.GlobalSearchAsync(query, results =>
        {
            foreach (var m in results.Items.Take(8))
            {
                Candidates.Add(new LinkCandidate(m, results.SourceName));
            }
        }), busy: false);
    }

    /// <summary>
    /// Links (or re-links) an entry. Changing the source of a linked title takes the old title out of
    /// the library here only: it is no longer linked, so AniList keeps the entry.
    /// </summary>
    public async Task<bool> LinkAsync(TrackedRow row, LinkCandidate pick)
    {
        var old = row.Item.TitleId;
        var failed = await Attempt(async () =>
        {
            var id = await Core.TrackerLinkAsync(Core.Preferred, row.Item.MediaId, pick.Manga.SourceId, pick.Manga.Key);
            if (old is { } oldId && oldId != id)
            {
                await Core.RemoveFromLibraryAsync(oldId);
            }
        });
        await LoadAsync();
        return failed is null;
    }

    /// <summary>Searches the sources again for every title that found nothing.</summary>
    public Task SearchAgainAsync() => Attempt(() => Core.TrackerSearchAgainAsync(Core.Preferred), busy: false);

    /// <summary>Unlinks: the title stays in the library, AniList is untouched.</summary>
    public async Task UnlinkAsync(TrackedRow row)
    {
        if (row.Item.TitleId is { } id)
        {
            await Attempt(() => Core.TrackerUnlinkAsync(id), busy: false);
        }
        await LoadAsync();
    }

    /// <summary>Removed on AniList → "Keep (stop tracking)".</summary>
    public async Task KeepAsync(TrackedRow row)
    {
        await Attempt(() => Core.TrackerForgetAsync(Core.Preferred, row.Item.MediaId), busy: false);
        Removed.Remove(row);
        HasRemoved = Removed.Count > 0;
        OnPropertyChanged(nameof(HasNothing));
    }

    /// <summary>Removed on AniList → "Remove from library".</summary>
    public async Task RemoveAsync(TrackedRow row)
    {
        await Attempt(async () =>
        {
            if (row.Item.TitleId is { } id)
            {
                await Core.RemoveFromLibraryAsync(id);
            }
            else
            {
                await Core.TrackerForgetAsync(Core.Preferred, row.Item.MediaId);
            }
        }, busy: false);
        Removed.Remove(row);
        HasRemoved = Removed.Count > 0;
        OnPropertyChanged(nameof(HasNothing));
    }
}
