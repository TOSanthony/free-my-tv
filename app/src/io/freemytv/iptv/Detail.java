package io.freemytv.iptv;

import java.util.ArrayList;
import java.util.List;

/** What a movie or a series says about itself, read when its page opens. */
final class Detail {
    String plot = "";
    /** Year, genre, length, rating: one line. */
    String meta = "";
    /** A wide picture of the film (backdrop), "" when the server gives none. */
    String backdrop = "";
    /** The trailer's YouTube reference (an id or an address), "" when the server gives none. */
    String trailer = "";
    final List<Episode> episodes = new ArrayList<Episode>();
}
