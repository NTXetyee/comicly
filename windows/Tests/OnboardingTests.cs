using Comicly.ViewModels;
using Xunit;

namespace Comicly.Tests;

public sealed class OnboardingTests
{
    [Fact]
    public async Task First_launch_shows_welcome_then_sources()
    {
        var vm = new OnboardingViewModel(new InMemoryOnboardingStore());
        await vm.LoadAsync();

        Assert.True(vm.IsActive);
        Assert.Equal(["O1", "O4"], vm.Steps.Select(s => s.Id));
        Assert.Equal("Welcome to Comicly", vm.Current!.Title);
        Assert.Equal("Step 1 of 2", vm.ProgressText);
        Assert.False(vm.CanGoBack);

        await vm.NextAsync();
        Assert.Equal(OnboardingStepKind.Sources, vm.Current!.Kind);
        Assert.Equal("Later", vm.Current.SkipText);
        Assert.True(vm.CanGoBack);
    }

    [Fact]
    public async Task Finishing_every_step_ends_onboarding_and_it_stays_done()
    {
        var store = new InMemoryOnboardingStore();
        var vm = new OnboardingViewModel(store);
        var finished = false;
        vm.Finished += (_, _) => finished = true;
        await vm.LoadAsync();

        await vm.NextAsync();
        await vm.SkipAsync(); // "Later" on Sources

        Assert.True(finished);
        Assert.False(vm.IsActive);
        Assert.Empty(await store.GetPendingStepsAsync());

        var again = new OnboardingViewModel(store);
        await again.LoadAsync();
        Assert.False(again.IsActive);
    }

    [Fact]
    public async Task Skip_on_welcome_skips_the_whole_setup()
    {
        var store = new InMemoryOnboardingStore();
        var vm = new OnboardingViewModel(store);
        await vm.LoadAsync();

        await vm.SkipAsync();

        Assert.False(vm.IsActive);
        Assert.Empty(await store.GetPendingStepsAsync());
    }

    [Fact]
    public async Task Back_returns_to_the_previous_step()
    {
        var vm = new OnboardingViewModel(new InMemoryOnboardingStore());
        await vm.LoadAsync();
        await vm.NextAsync();

        vm.Back();

        Assert.Equal(OnboardingStepKind.Welcome, vm.Current!.Kind);
    }

    [Fact]
    public void Tracker_step_names_anilist_and_the_hand_edited_trackers()
    {
        var step = OnboardingStepInfo.For(OnboardingStepKind.Tracker);
        Assert.Equal(("O2", "Pick your preferred tracker", "Skip"), (step.Id, step.Title, step.SkipText));
        Assert.Equal("Not connected", OnboardingTracker.Status(null));
        Assert.Equal("Signed in as ntx", OnboardingTracker.Status("ntx"));
        Assert.Equal("Signs in on MangaBaka's page.", OnboardingTracker.ChoiceText(Comicly.Core.Tracker.MangaBaka));
        Assert.DoesNotContain("MangaDex", OnboardingTracker.OthersText);
    }

    [Fact]
    public async Task Only_new_steps_are_shown_to_an_existing_user()
    {
        var vm = new OnboardingViewModel(new FixedStore([OnboardingStepKind.Tracker]));
        await vm.LoadAsync();

        Assert.Equal(["O2"], vm.Steps.Select(s => s.Id));
    }

    private sealed class FixedStore(List<OnboardingStepKind> pending) : IOnboardingStore
    {
        public Task<IReadOnlyList<OnboardingStepKind>> GetPendingStepsAsync() =>
            Task.FromResult<IReadOnlyList<OnboardingStepKind>>(pending.ToList());

        public Task CompleteStepAsync(OnboardingStepKind step)
        {
            pending.Remove(step);
            return Task.CompletedTask;
        }
    }
}
