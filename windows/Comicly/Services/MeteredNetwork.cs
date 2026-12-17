using Windows.Networking.Connectivity;

namespace Comicly.Services;

/// <summary>"Only on unmetered networks" for library refresh: Windows' own connection cost.</summary>
internal static class MeteredNetwork
{
    public static bool IsUnmetered()
    {
        try
        {
            var cost = NetworkInformation.GetInternetConnectionProfile()?.GetConnectionCost();
            return cost is null || cost.NetworkCostType is NetworkCostType.Unrestricted or NetworkCostType.Unknown;
        }
        catch (Exception)
        {
            return true;
        }
    }
}
