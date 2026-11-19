# Reddit Wallpaper

Android app that rotates your wallpaper from favourite subreddits and saved pictures.

## ⚠️ Status: Reddit fetching is currently broken

Reddit ended its RSS feeds on **November 13, 2026**. This app fetched posts
anonymously through those feeds (`new.rss`, `hot.rss`, `top.rss`), so browsing
and rotating from subreddits no longer works. Every subreddit request now returns
HTTP 404, which the app reports as "Subreddit r/… does not exist or is private".

Reddit's unauthenticated `.json` endpoints were already blocked (HTTP 403) from
late May 2026, and its public Data API is being closed in stages through March 2027,
so there is no anonymous way to read Reddit from the app.

### What still works
- **Saved Pics** as the rotation source: rotating picks a random saved favourite and
  sets it immediately, with no network fetch and no rate-limit wait.
- Favourites, history, scheduling and the widget.

### Plan
We will migrate to a new image provider. **Pixabay** is a good candidate. This is
not decided yet: its API terms, rate limits and image quality for wallpapers still
need to be checked before committing to it.
