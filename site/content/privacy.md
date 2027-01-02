title: Comicly privacy policy
description: What the Comicly comic reader keeps, what it sends, to whom and why. There is no Comicly server, account, telemetry or advertising, so nothing about you reaches its makers.
path: privacy/
lang: en
updated: 2027-01-02
---
# Privacy policy

**We don't collect anything about you.** Comicly has no server, no user database, no accounts, no ads and no telemetry. What you read and who you are never reaches us, so we can't look at it, lose it or sell it.

Your library stays on your device. Comicly does connect to other services when you use them, such as a tracker you sign in to. Newer versions also ask GitHub for updates by themselves, which you can turn off. This page lists each one, what it gets and why.

It covers Comicly for Windows, Android, iPhone and iPad, and this website. Last changed on 2 January 2027.

## What stays on your device

| What | Why Comicly keeps it | Where |
|---|---|---|
| Your library, folders, reading history and settings | To show your library and open a chapter where you stopped | Comicly's own database file, on your device |
| Downloaded chapters | To read offline | Your device |
| Tracker and Google sign-in keys | To keep you signed in | Windows Credential Manager; encrypted with Android Keystore on Android; the Keychain on iPhone and iPad |
| Cookies from sites that check your browser | So a source that asks for a check keeps working | Comicly's own data on your device |
| Error logs | To find out what went wrong | Your device. Comicly never sends them |
| Backups | To get your library back | Your device, or the folder you choose |

The library file isn't encrypted. If a source has settings where you type a sign-in, those are saved in it too, so someone who can open your files could read them.

Your own comic files stay where they are; on Android, iPhone and iPad Comicly keeps a copy of its own. Upscaling runs on your device, so no page is sent away for it.

On Windows, Comicly's data is in `%LOCALAPPDATA%\Comicly` and the automatic backups are in `Documents\Comicly\Backups`, unless you choose another folder. On iPhone and iPad, automatic backups are in Comicly's folder in the Files app, and your library is part of the device's own iCloud backup if you have that on. If a backup service such as OneDrive copies your Documents, it copies those backups too.

## What is sent, to whom and why

Comicly talks to these services straight from your device. Nothing passes through us.

| Service | What it gets | Why | When |
|---|---|---|---|
| Trackers: AniList, MyAnimeList, Kitsu, MangaUpdates, MangaBaka | Your sign-in, the titles you search for or track, and their status, chapters read and score | To keep your list there up to date | When you use that tracker |
| Sources and source lists you add | Your searches and the titles, chapters and pictures you open or download. Your sign-in, if a source asks for one | To show you the comic | When you use the source, and when Comicly looks for new chapters or updates to it |
| Google Drive, if you sign in with Google (from version 2.1 on Windows) | See the next section | To keep your devices the same | Only if you turn on sync this way |
| A sync folder you choose, such as one in Google Drive, OneDrive or Syncthing | See the next section | To keep your devices the same | Only if you turn on sync this way |
| GitHub (from version 2.1 on Windows and 1.9.1 on Android) | A request for the list of Comicly's versions, and for the new one. Nothing about you or your library | To offer you updates | At most once a day by itself, and when you look for updates. You can turn it off in Settings |

Like every website you visit, these services also see your IP address and basic technical details about the request. What they do with it is up to them, so read their own privacy policies. We don't run them, and they don't tell us anything about you.

**Passwords.** Kitsu and MangaUpdates ask for your password inside Comicly. It goes straight to that service once, to sign you in, and Comicly doesn't save it. AniList, MyAnimeList and MangaBaka use their own sign-in page.

**Your main tracker and the others.** Comicly updates your main tracker by itself as you read. It changes the others only when you save a change.

## Sync between your devices

Sync is off until you turn it on. Comicly then writes one file for each device. It holds the device's name, your library, folders, reading history, source lists and sources, and what you removed. Sources you installed from a file are copied along too.

It leaves out your sign-ins, settings, downloads and own comic files. Comicly doesn't encrypt these files itself.

There are two ways to sync.

### Sign in with Google

You sign in on Google's own page in your browser, so Comicly never sees your password. This is what Comicly does with your Google account:

- **What it can reach:** only a hidden folder that Google Drive keeps for Comicly. It can't see, change or delete any other file in your Drive.
- **What it reads:** its own sync files in that folder, and the email address or name of your account.
- **What it does with them:** it uses the files to keep your library the same on your devices, and shows the address in Settings so you know which account is signed in. Nothing else.
- **Where they are kept:** the files in your own Google Drive and on your devices. The address and the sign-in key stay on your device.
- **Who gets them:** nobody. They are never sent to us or anyone else, sold, used for ads or used to train AI.

Comicly's use and transfer of information received from Google APIs to any other app will adhere to the [Google API Services User Data Policy](https://developers.google.com/terms/api-services-user-data-policy), including the Limited Use requirements.

### A folder you choose

Comicly writes the files to a folder called `Comicly Sync` inside it, and only reads and writes files there. The app that looks after the folder, such as OneDrive, copies them to your other devices under its own privacy policy. Anyone you share that folder with can read them.

## Backups

A backup holds your library, reading history, sources, tracker links and some settings. It leaves out your tracker and Google sign-ins, cookies and downloads. It isn't encrypted, so take care who you give it to.

## How to delete your data

- **Sign out of a tracker:** in Comicly's tracking settings. This deletes the sign-in key from your device. Your list on the tracker stays until you delete it there.
- **Delete everything on Windows:** uninstall Comicly and tick **Also delete my library, tracker sign-ins and downloads**. Backups in Documents stay until you delete them.
- **Delete everything on Android:** uninstall Comicly. Backups or other files you saved outside the app stay until you delete them.
- **Delete synced data, with Google:** choose **Sign out** under **Settings › Sync between devices**. This deletes that device's file from your Drive and the sign-in key from the device. To delete everything at once, open Google Drive's settings in a browser, then **Manage apps**, and delete Comicly's hidden data there.
- **Take back Comicly's access to Google:** remove Comicly in [your Google account](https://myaccount.google.com/connections).
- **Delete synced data, with a folder:** delete the `Comicly Sync` folder.

We have no copy, so there is nothing to ask us to delete.

## This website and downloads

This website has no cookies, analytics or ads. GitHub hosts it, along with Comicly's downloads and source code, so GitHub sees your IP address when you visit or download. It shows us totals, such as how often a file was downloaded and how many people visited the project page, but not who they were. See [GitHub's privacy statement](https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement).

## Check it yourself

Comicly is open source. You can read in the [source code](https://github.com/NTXetyee/comicly) what it stores and sends.

## Changes and questions

If Comicly starts to send or keep something new, we'll update this page. [Every earlier version](https://github.com/NTXetyee/comicly/commits/main/site/content/privacy.md) stays public.

Questions? Write to [comicly-app@googlegroups.com](mailto:comicly-app@googlegroups.com), or [open an issue on GitHub](https://github.com/NTXetyee/comicly/issues). Issues are public, so leave out anything private.
