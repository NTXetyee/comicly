using Windows.Security.Credentials;

namespace Comicly.Services;

/// <summary>
/// Tracker tokens in Windows' PasswordVault (Credential Manager), never in files or the
/// database. One credential per tracker under the resource "Comicly".
/// </summary>
internal static class TokenStore
{
    private const string Resource = "Comicly";

    // Credential Manager holds at most 2560 bytes per password (1280 UTF-16 characters), and a
    // MyAnimeList token pair is longer: long tokens go in parts ("myanimelist", "myanimelist#1"…).
    private const int PartLength = 1000;

    /// <summary>Not a tracker: sync between devices through Google Drive.</summary>
    public const string GoogleDrive = "googledrive";

    public static string KeyFor(Comicly.Core.Tracker tracker) => tracker switch
    {
        Comicly.Core.Tracker.AniList => "anilist",
        Comicly.Core.Tracker.MyAnimeList => "myanimelist",
        Comicly.Core.Tracker.Kitsu => "kitsu",
        Comicly.Core.Tracker.MangaUpdates => "mangaupdates",
        Comicly.Core.Tracker.MangaDex => "mangadex",
        Comicly.Core.Tracker.MangaBaka => "mangabaka",
        _ => tracker.ToString().ToLowerInvariant(),
    };

    public static string? Load(string tracker)
    {
        var first = LoadOne(tracker);
        if (first is null)
        {
            return null;
        }
        var whole = new System.Text.StringBuilder(first);
        for (var i = 1; LoadOne($"{tracker}#{i}") is { } part; i++)
        {
            whole.Append(part);
        }
        return whole.ToString();
    }

    public static void Save(string tracker, string token)
    {
        Delete(tracker);
        var vault = new PasswordVault();
        for (var i = 0; i * PartLength < token.Length; i++)
        {
            var part = token.Substring(i * PartLength, Math.Min(PartLength, token.Length - (i * PartLength)));
            vault.Add(new PasswordCredential(Resource, i == 0 ? tracker : $"{tracker}#{i}", part));
        }
    }

    public static void Delete(string tracker)
    {
        DeleteOne(tracker);
        for (var i = 1; i < 32 && DeleteOne($"{tracker}#{i}"); i++)
        {
        }
    }

    /// <summary>Every sign-in, also of trackers this version doesn't know (uninstalling).</summary>
    public static void DeleteAll()
    {
        var vault = new PasswordVault();
        foreach (var credential in vault.RetrieveAll().Where(c => c.Resource == Resource))
        {
            vault.Remove(credential);
        }
    }

    private static string? LoadOne(string name)
    {
        try
        {
            var credential = new PasswordVault().Retrieve(Resource, name);
            credential.RetrievePassword();
            return credential.Password;
        }
        catch (Exception e) when (e is System.Runtime.InteropServices.COMException or UnauthorizedAccessException)
        {
            // Not stored (the vault throws when the credential doesn't exist).
            return null;
        }
    }

    private static bool DeleteOne(string name)
    {
        try
        {
            var vault = new PasswordVault();
            vault.Remove(vault.Retrieve(Resource, name));
            return true;
        }
        catch (Exception e) when (e is System.Runtime.InteropServices.COMException or UnauthorizedAccessException)
        {
            return false;
        }
    }
}
