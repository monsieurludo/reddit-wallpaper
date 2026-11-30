# Reddit Wallpaper

Android app that rotates your wallpaper from favourite subreddits and saved pictures.

## How posts are fetched

Reddit ended its RSS feeds on **November 13, 2026**, and its unauthenticated `.json`
endpoints have been blocked since late May 2026, so there is no anonymous way to read
Reddit directly. The app now reads the [Arctic Shift](https://github.com/ArthurHeitmann/arctic_shift/tree/master/api)
public Reddit archive instead:

    GET https://arctic-shift.photon-reddit.com/api/posts/search?subreddit=<sub>&before=2d&sort=desc&limit=100

- Only posts **older than 2 days** are requested. The archive stores a score of ~1 until
  it syncs real scores (~36h after posting), so older posts make score ranking meaningful.
- Image posts only (`post_hint == "image"`), NSFW excluded. Gallery posts are skipped
  because the API's `fields` filter doesn't expose their image data.
- Wallpapers are decoded in memory from `i.redd.it` and never saved to disk; the Coil
  disk cache is disabled.
- The archive is a volunteer-run service with no uptime guarantees. If it is down,
  Saved Pics rotation still works with no network fetch.

## Falling back to the RSS version

The last RSS-based code is tagged `reddit-rss-final`. If Reddit RSS ever returns:

    git checkout reddit-rss-final
