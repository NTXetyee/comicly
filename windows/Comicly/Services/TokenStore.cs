using Windows.Security.Credentials;

namespace Comicly.Services;

/// <summary>
/// Tracker tokens in Windows' PasswordVault (Credential Manager), never in files or the
/// database. One credential per tracker under the resource "Comicly".
/// </summary>
internal static class TokenStore
{
    private const string Resource = "Comicly";

    public static string? Load(string tracker)
    {
        try
        {
            var credential = new PasswordVault().Retrieve(Resource, tracker);
            credential.RetrievePassword();
            return credential.Password;
        }
        catch (Exception e) when (e is System.Runtime.InteropServices.COMException or UnauthorizedAccessException)
        {
            // Not stored (the vault throws when the credential doesn't exist).
            return null;
        }
    }

    public static void Save(string tracker, string token)
    {
        Delete(tracker);
        new PasswordVault().Add(new PasswordCredential(Resource, tracker, token));
    }

    public static void Delete(string tracker)
    {
        try
        {
            var vault = new PasswordVault();
            vault.Remove(vault.Retrieve(Resource, tracker));
        }
        catch (Exception e) when (e is System.Runtime.InteropServices.COMException or UnauthorizedAccessException)
        {
        }
    }
}
