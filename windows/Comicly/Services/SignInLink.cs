using Comicly.ViewModels.Services;
using Microsoft.Win32;

namespace Comicly.Services;

/// <summary>
/// <c>comicly:</c> links, for this Windows user and only while a sign-in waits for its answer: the copy of Comicly that
/// started the sign-in gets it, wherever it lies, and nothing is left in Windows afterwards.
/// </summary>
internal static class SignInLink
{
    private const string Key = @"Software\Classes\comicly";

    private static string Exe => $"\"{Environment.ProcessPath}\"";

    public static void Register(string pipe)
    {
        using var key = Registry.CurrentUser.CreateSubKey(Key);
        key.SetValue(null, "URL:Comicly");
        key.SetValue("URL Protocol", "");
        using var command = key.CreateSubKey(@"shell\open\command");
        command.SetValue(null, $"{Exe} {SignInReply.Argument} {pipe} \"%1\"");
    }

    /// <summary>Takes it back, unless another sign-in has it now. Without <paramref name="pipe"/>: whatever this copy left.</summary>
    public static void Unregister(string? pipe = null)
    {
        string? command;
        using (var key = Registry.CurrentUser.OpenSubKey(Key + @"\shell\open\command"))
        {
            command = key?.GetValue(null) as string;
        }
        if (command is not null && (pipe is null
            ? command.StartsWith(Exe, StringComparison.OrdinalIgnoreCase)
            : command.Contains(pipe, StringComparison.Ordinal)))
        {
            Registry.CurrentUser.DeleteSubKeyTree(Key, throwOnMissingSubKey: false);
        }
    }
}
