using Comicly.Core;

namespace Comicly.ViewModels.Models;

/// <summary>Trackers' names as the app shows them.</summary>
public static class TrackerNames
{
    public static string Name(Tracker t) => t switch
    {
        Tracker.AniList => "AniList",
        Tracker.MyAnimeList => "MyAnimeList",
        Tracker.Kitsu => "Kitsu",
        Tracker.MangaUpdates => "MangaUpdates",
        Tracker.MangaDex => "MangaDex",
        Tracker.MangaBaka => "MangaBaka",
        _ => t.ToString(),
    };
}
