package io.freemytv.iptv;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads an M3U or M3U8 playlist. */
final class M3u {
    private static final Pattern ATTR = Pattern.compile("([A-Za-z0-9_-]+)=\"([^\"]*)\"");

    private M3u() {}

    static int kindOf(String url) {
        if (url.contains("/movie/")) return 1;
        if (url.contains("/series/")) return 2;
        return 0;
    }

    static List<Channel> parse(InputStream in) throws IOException {
        BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"), 1 << 16);
        List<Channel> out = new ArrayList<Channel>();
        String line;
        String name = null, group = null, logo = null, epg = null, extgrp = null;
        boolean first = true;
        while ((line = r.readLine()) != null) {
            if (first) {
                first = false;
                if (line.startsWith("﻿")) line = line.substring(1);
            }
            line = line.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("#EXTINF")) {
                int comma = -1;
                boolean quoted = false;
                for (int i = 0; i < line.length(); i++) {
                    char ch = line.charAt(i);
                    if (ch == '"') quoted = !quoted;
                    else if (ch == ',' && !quoted) { comma = i; break; }
                }
                String head = comma < 0 ? line : line.substring(0, comma);
                name = comma < 0 ? "" : line.substring(comma + 1).trim();
                group = null;
                logo = null;
                epg = null;
                String tvgName = null;
                Matcher m = ATTR.matcher(head);
                while (m.find()) {
                    String key = m.group(1).toLowerCase(Locale.ROOT);
                    String val = m.group(2);
                    if (key.equals("tvg-id")) epg = val;
                    else if (key.equals("tvg-logo")) logo = val;
                    else if (key.equals("group-title")) group = val;
                    else if (key.equals("tvg-name")) tvgName = val;
                }
                if (name.isEmpty() && tvgName != null) name = tvgName;
            } else if (line.startsWith("#EXTGRP:")) {
                extgrp = line.substring(8).trim();
            } else if (line.startsWith("#")) {
                continue;
            } else {
                String n = name != null ? name : line;
                String g = group != null && !group.isEmpty() ? group : (extgrp != null && !extgrp.isEmpty() ? extgrp : "Sans groupe");
                out.add(new Channel(n, g, logo, line, epg, kindOf(line)));
                name = null;
                group = null;
                logo = null;
                epg = null;
            }
        }
        return out;
    }
}
