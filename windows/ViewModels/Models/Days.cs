using System.Globalization;

namespace Comicly.ViewModels.Models;

/// <summary>Day headings in History and Updates, in the order the reader's own Windows writes dates.</summary>
public static class Days
{
    /// <summary>"Saturday, March 9"; a day of another year says which.</summary>
    public static string Heading(DateTime day, DateTime today) => day.Year == today.Year
        ? $"{day.ToString("dddd", CultureInfo.CurrentCulture)}, {day.ToString("M", CultureInfo.CurrentCulture)}"
        : day.ToString("D", CultureInfo.CurrentCulture);
}
