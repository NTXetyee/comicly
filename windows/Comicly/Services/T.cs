using Microsoft.UI.Xaml.Markup;

namespace Comicly.Services;

/// <summary>
/// A text in XAML, in the app's language: Text="{l:T Text='Back up now'}". XAML has no way to write an apostrophe
/// inside the quotes, so ` stands for it.
/// </summary>
[MarkupExtensionReturnType(ReturnType = typeof(string))]
public sealed partial class TExtension : MarkupExtension
{
    public string Text { get; set; } = "";

    protected override object ProvideValue() => L.T(Text.Replace('`', '\''));
}
