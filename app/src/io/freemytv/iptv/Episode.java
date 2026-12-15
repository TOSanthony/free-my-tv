package io.freemytv.iptv;

/** One episode of a series. */
final class Episode {
    final int season;
    final int number;
    final String title;
    final String url;
    final String plot;
    /** The server's picture of the episode, "" when it gives none. */
    final String image;

    Episode(int season, int number, String title, String url, String plot) {
        this(season, number, title, url, plot, "");
    }

    Episode(int season, int number, String title, String url, String plot, String image) {
        this.image = image == null ? "" : image;
        this.season = season;
        this.number = number;
        this.title = title;
        this.url = url;
        this.plot = plot;
    }

    /** "S1 E3 · Title". */
    String label() {
        String t = title == null ? "" : title.trim();
        return "S" + season + " E" + number + (t.isEmpty() ? "" : " · " + t);
    }
}
