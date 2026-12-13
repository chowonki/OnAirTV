package kr.onair.tv;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** A logical channel. Each URL plays the same station, in original playlist order. */
public final class Channel {
    public final String key, id, number, name, group;
    final String tvgName;
    public final boolean radio;
    public final List<String> urls;

    Channel(String key, String id, String number, String name, String group,
            boolean radio, List<String> urls) {
        this(key, id, number, name, group, radio, urls, "");
    }

    Channel(String key, String id, String number, String name, String group,
            boolean radio, List<String> urls, String tvgName) {
        this.key = key;
        this.tvgName = tvgName;
        this.id = id;
        this.number = number;
        this.name = name;
        this.group = group;
        this.radio = radio;
        this.urls = Collections.unmodifiableList(new ArrayList<>(urls));
    }
}
