 <img width="200" height="200" style="display: block; border-radius: 9999px;" src="metadata/en-US/images/icon.png">

# Global Icon Pack
Apply icon packs across launchers, Settings, Recent Apps and compatible System UI surfaces.

This fork is maintained at [4oOkSk/global-icon-pack-android](https://github.com/4oOkSk/global-icon-pack-android),
on branch `connecat/android17-notification-icons`. Upstream is [RichardLuo0/global-icon-pack-android](https://github.com/RichardLuo0/global-icon-pack-android).
See [builds and device checks](docs/fork.md#builds-and-checks) and [notification support](docs/fork.md#functional-and-runtime-boundaries).

![GitHub Repo stars](https://img.shields.io/github/stars/RichardLuo0/global-icon-pack-android?style=for-the-badge&color=%23FF9800)
![IzzyOnDroid](https://img.shields.io/endpoint?url=https://apt.izzysoft.de/fdroid/api/v1/shield/com.richardluo.globalIconPack&style=for-the-badge&color=%234CAF50)

Upstream APK distribution:

[<img src="https://gitlab.com/IzzyOnDroid/repo/-/raw/master/assets/IzzyOnDroid.png" alt="Get the upstream APK on IzzyOnDroid" height="80">](https://apt.izzysoft.de/fdroid/index/apk/com.richardluo.globalIconPack)

## Preview
<div>
    <img src="metadata/en-US/images/phoneScreenshots/1.png" width="200" />
    <img src="metadata/en-US/images/phoneScreenshots/2.png" width="200" />
    <img src="metadata/en-US/images/phoneScreenshots/3.png" width="200" />
    <img src="metadata/en-US/images/phoneScreenshots/4.png" width="200" />
    <img src="metadata/en-US/images/phoneScreenshots/5.png" width="200" />
    <img src="metadata/en-US/images/phoneScreenshots/6.png" width="200" />
</div>

## Requirements
* LSPosed with the modern libxposed API declared in [module.prop](app/src/main/resources/META-INF/xposed/module.prop).
* Android 8.1+; notification icons require Android 9+ and compatible System UI. Some features require an AOSP-like OS.

## Installation
1. Install this fork, select target apps in LSPosed, grant root and choose an icon pack.
2. For other Launcher3 launchers, enter the package name in Pixel settings.
3. Use the overflow menu for affected processes only: `Restart SystemUI`, `Clear DB & Restart Pixel Launcher` or `Restart Others`. **The Pixel Launcher action deletes its icon cache database `app_icons.db` before restart.**

## Notes
### Modes
* Prefer share mode, fall back to provider, or diagnose startup failures in local mode (no variants).
* Share mode uses a valid saved path under `/data/misc/<application-id>/` or defaults to `iconPack.db` there. Release uses `com.richardluo.globalIconPack`, `debugApp` uses `com.richardluo.globalIconPack.fork`. Clean up only the confirmed variant's database.
### Tips
* Long-press a choice to try it as a calendar icon. `Modified` preserves variants and adds only new icons on updates; check for missing entries.
* Framework hooks allow package visibility, shortcut variants and cross-user app access. Limit scope to the features you need.
### Launcher 3
* Other launcher families may lack features. Recents uses your default launcher unless QuickSwitch overrides it; scope the active recents provider.
### For icon pack developers
* You can create a shortcut record by appending `@` to the end of package name, and shortcut id as classname.

## Known Issues
* Failed database migration: confirm the [variant, mode](#modes) and active copy. Stop writers before retrying a busy database. Handle failure to restrict the old copy's permissions separately. Keep both copies until verified.
* After OS updates, reselect affected LSPosed targets and open GIP to restore permissions. For clipped splash icons, reoptimize System UI in LSPosed. [Restart affected processes](#installation).
* If activation looks stale, force-stop and reopen GIP. Test compatibility below Android 14 on your device.

## Help with Localization
<a href="https://crowdin.com/project/global-icon-pack-android" rel="nofollow"><img style="width:140;height:40px" src="https://badges.crowdin.net/badge/light/crowdin-on-dark.png" srcset="https://badges.crowdin.net/badge/light/crowdin-on-dark.png 1x,https://badges.crowdin.net/badge/light/crowdin-on-dark@2x.png 2x" alt="Crowdin | Agile localization for tech companies" /></a>

### Main Translators
The list may not be latest.
- Chinese Simplified
  - RichardLuo
- German
  - elisenlebkuch
  - Max
- Russian
  - Кирилл Гук
  - Artem Dreznel
- Chinese Traditional
  - Jia-Bin
- Turkish
  - Holi
- French
  - MickMick21
  - Jules
- Portuguese
  - Cauã

## Disclaimer
> [!WARNING]
> * Please note that this module may not be fully compatible with all custom ROMs. 
> * I do not take any responsibility for any damage or issues that may occur to your device.
