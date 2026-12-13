package kr.onair.tv;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Immutable snapshots can be read on the UI thread while a new schedule downloads. */
public final class Guide {
    public static final class Program {
        public final long start, end;
        public final String title, description, category, rating, cast, episode, subtitle;

        public Program(long start, long end, String title, String description) {
            this(start, end, title, description, "", "", "", "", "");
        }

        public Program(long start, long end, String title, String description, String category,
                       String rating, String cast, String episode, String subtitle) {
            this.start = start;
            this.end = end;
            this.title = clean(title);
            this.description = clean(description);
            this.category = clean(category);
            this.rating = clean(rating);
            this.cast = clean(cast);
            this.episode = clean(episode);
            this.subtitle = clean(subtitle);
        }

        Program slice(long from, long until) {
            if (from == start && until == end) return this;
            return new Program(from, until, title, description, category, rating, cast, episode, subtitle);
        }

        private Program addDetails(Program other) {
            if (start != other.start || end != other.end || !sameShow(this, other)) return this;
            String text = description;
            if (text.isEmpty()) text = other.description;
            else if (text.endsWith("...") || text.endsWith("…")) {
                String prefix = text.substring(0, text.length() - (text.endsWith("…") ? 1 : 3)).trim();
                if (!prefix.isEmpty() && other.description.startsWith(prefix)
                        && other.description.length() > prefix.length()) text = other.description;
            }
            return new Program(start, end, title, text, first(category, other.category),
                    first(rating, other.rating), first(cast, other.cast),
                    first(episode, other.episode), first(subtitle, other.subtitle));
        }
    }

    private static String clean(String s) { return s == null ? "" : s.trim(); }
    private static String first(String s, String fallback) { return s.isEmpty() ? fallback : s; }
    private static String folded(String s) {
        return Normalizer.normalize(clean(s), Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    }

    private static final Pattern CHANNEL_NUMBER = Pattern.compile("^\\d{1,4}\\s+(?=\\D)");
    private static final Pattern CHANNEL_SUFFIX = Pattern.compile(
            "(?:\\.kr|[\\s._-]*(?:\\((?:수어방송|유료|HD|UHD|4K|대체\\s*\\d+)\\)|\\[(?:HD|UHD|4K)\\])|[\\s._-]+(?:HD|UHD|4K))$", Pattern.CASE_INSENSITIVE);
    private static final Pattern SEPARATORS = Pattern.compile("[\\s._·-]+");

    private static String stationKey(String name) {
        String s = CHANNEL_NUMBER.matcher(folded(name)).replaceFirst("");
        for (int i = 0; i < 3; i++) s = CHANNEL_SUFFIX.matcher(s).replaceFirst("");
        // Keep digits and '+' significant: SPOTV, SPOTV2, Prime and Prime+ are different channels.
        return SEPARATORS.matcher(s).replaceAll("");
    }

    private static final Pattern REPEAT = Pattern.compile(
            "(?:^|\\s)(?:재방송|재방|rerun)$|[\\[(<]\\s*(?:재|재방송|재방|재송|rerun|repeat|r)\\s*[\\])>]");
    private static final Pattern EPISODE = Pattern.compile(
            "(?:[\\[(<]\\s*)?(?:제\\s*)?0*(\\d{1,6})\\s*(?:회|화)(?:\\s*[\\])>])?$");
    private static final Pattern NUMBERED = Pattern.compile("(?:제|ep\\.?|episode)?\\s*0*(\\d{1,6})\\s*(?:회|화)?");
    private static final Pattern TITLE_SEPARATORS = Pattern.compile("[\\s·:：,._-]+");

    private static String titleKey(String text) {
        return TITLE_SEPARATORS.matcher(folded(text)).replaceAll("");
    }

    private static final class Show {
        final String title, episode, detail;
        final boolean consistent;
        Show(Program p) {
            String name = REPEAT.matcher(folded(p.title)).replaceAll("").trim();
            String sub = titleKey(p.subtitle);
            int angle = name.lastIndexOf('<');
            if (angle > 0 && name.endsWith(">")) {
                String part = titleKey(name.substring(angle + 1, name.length() - 1));
                if (sub.isEmpty() || part.equals(sub)) {
                    sub = part;
                    name = name.substring(0, angle).trim();
                }
            }
            String ep = folded(p.episode);
            Matcher numbered = NUMBERED.matcher(ep);
            if (numbered.matches()) ep = numbered.group(1);
            Matcher m = EPISODE.matcher(name);
            boolean ok = true;
            if (m.find() && m.start() > 0) {
                if (!ep.isEmpty() && !ep.equals(m.group(1))) ok = false;
                ep = m.group(1);
                name = name.substring(0, m.start());
            }
            title = titleKey(name);
            episode = ep;
            detail = sub;
            consistent = ok;
        }
    }

    private static boolean compatible(String a, String b) {
        return a.isEmpty() || b.isEmpty() || a.equals(b);
    }

    private static boolean sameShow(Program a, Program b) {
        Show x = new Show(a), y = new Show(b);
        return x.consistent && y.consistent && !x.title.isEmpty() && x.title.equals(y.title)
                && compatible(x.episode, y.episode) && compatible(x.detail, y.detail);
    }

    final Map<String, List<Program>> stations;
    final Map<String, String> aliases;
    private final Map<String, String> normalized;
    private final int size;
    private final int retained;
    public static final Guide EMPTY = new Guide(Collections.emptyMap(), Collections.emptyMap());

    Guide(Map<String, List<Program>> data, Map<String, String> names) {
        this(data, names, 0);
    }

    Guide(Map<String, List<Program>> data, Map<String, String> names, int retainedChannels) {
        retained = retainedChannels;
        Map<String, List<Program>> byStation = new HashMap<>();
        int count = 0;
        for (Map.Entry<String, List<Program>> entry : data.entrySet()) {
            List<Program> shows = new ArrayList<>(entry.getValue());
            Collections.sort(shows, (a,b) -> Long.compare(a.start, b.start));
            if (!shows.isEmpty()) {
                byStation.put(entry.getKey(), Collections.unmodifiableList(shows));
                count += shows.size();
            }
        }
        stations = Collections.unmodifiableMap(byStation);
        aliases = Collections.unmodifiableMap(new HashMap<>(names));
        Map<String, String> keys = new HashMap<>();
        for (String id : stations.keySet()) index(keys, id, id);
        for (Map.Entry<String,String> alias : aliases.entrySet()) {
            if (stations.containsKey(alias.getValue())) index(keys, alias.getKey(), alias.getValue());
        }
        normalized = Collections.unmodifiableMap(keys);
        size = count;
    }

    private static void index(Map<String,String> keys, String name, String id) {
        String key = stationKey(name);
        if (key.isEmpty()) return;
        String previous = keys.get(key);
        keys.put(key, previous == null || previous.equals(id) ? id : "");
    }

    private String exact(String probe) {
        if (probe == null || probe.isEmpty()) return null;
        if (stations.containsKey(probe)) return probe;
        String target = aliases.get(probe);
        return stations.containsKey(target) ? target : null;
    }

    private String resolve(String probe) {
        String found = exact(probe);
        if (found != null || probe == null || probe.isEmpty()) return found;
        String candidate = normalized.get(stationKey(probe));
        return candidate == null || candidate.isEmpty() ? null : candidate;
    }

    public int size() { return size; }
    public int retainedChannels() { return retained; }

    public List<Program> programs(Channel channel) {
        if (channel == null) return Collections.emptyList();
        String id = resolve(channel.id);
        if (id == null) id = resolve(channel.tvgName);
        if (id == null) id = resolve(channel.name);
        return id == null ? Collections.emptyList() : stations.get(id);
    }

    /** Enrich official times only when the station, programme and both timestamps agree. */
    public Guide enrich(Guide supplement) {
        if (supplement == null || supplement.size == 0 || size == 0) return this;
        Map<String, List<Program>> output = new HashMap<>(stations);
        Map<String, String> names = new HashMap<>();
        for (Map.Entry<String, String> alias : supplement.aliases.entrySet()) {
            if (stations.containsKey(alias.getValue())) names.put(alias.getKey(), alias.getValue());
        }
        names.putAll(aliases);
        for (Map.Entry<String,List<Program>> station : stations.entrySet()) {
            List<Program> extra = supplement.stations.get(station.getKey());
            if (extra == null) continue;
            List<Program> base = station.getValue();
            List<Program> merged = new ArrayList<>(base.size() + 1);
            long first = base.get(0).start;
            // B tv starts its list at the first show *starting* on a Seoul calendar day.
            // Accept just one adjacent programme that actually crosses that midnight.
            long midnight = first - ((first + 9L * 3600000) % 86400000L);
            int i = 0;
            while (i < extra.size() && extra.get(i).start < first) i++;
            if (i > 0 && first > midnight && first - midnight <= 6L * 3600000) {
                Program prior = extra.get(i - 1);
                if (prior.start < midnight && prior.end == first && prior.end - prior.start <= 12L * 3600000
                        && !prior.title.isEmpty() && (i < 2 || extra.get(i-2).end <= prior.start)) merged.add(prior);
            }
            for (Program p : base) {
                while (i < extra.size() && extra.get(i).start < p.start) i++;
                if (i < extra.size() && (i + 1 == extra.size() || extra.get(i+1).start != p.start))
                    p = p.addDetails(extra.get(i));
                merged.add(p);
            }
            output.put(station.getKey(), merged);
        }
        return new Guide(output, names, retained);
    }

    // Both inputs are ordered. Subtract the union of higher-priority intervals from
    // every fallback broadcast. Touching endpoints need no artificial +/- one minute.
    static List<Program> fillGaps(List<Program> fallback, List<Program> preferred) {
        List<Program> result = new ArrayList<>(preferred);
        int i = 0;
        for (Program p : fallback) {
            long cursor = p.start;
            while (i < preferred.size() && preferred.get(i).end <= cursor) i++;
            for (int j = i; j < preferred.size() && cursor < p.end; j++) {
                Program cover = preferred.get(j);
                if (cover.start >= p.end) break;
                if (cursor < cover.start) result.add(p.slice(cursor, cover.start));
                cursor = Math.max(cursor, cover.end);
            }
            if (cursor < p.end) result.add(p.slice(cursor, p.end));
        }
        Collections.sort(result, (a,b) -> Long.compare(a.start, b.start));
        return result;
    }

    // An overlapping custom listing must not obscure playback of its longer neighbour.
    private static List<Program> orderedCustom(List<Program> input) {
        List<Program> output = new ArrayList<>(input.size());
        for (Program p : input) {
            if (!output.isEmpty()) {
                int last = output.size() - 1;
                Program previous = output.get(last);
                if (p.end <= previous.end) continue;
                if (p.start == previous.start) output.remove(last);
                else if (p.start < previous.end) output.set(last, previous.slice(previous.start, p.start));
            }
            output.add(p);
        }
        return output;
    }

    /** A user XMLTV file overrides covered intervals without erasing other channels. */
    public Guide overlay(Guide custom) {
        if (custom == null || custom.size == 0) return this;
        Map<String, String> routes = new HashMap<>();
        for (String id : custom.stations.keySet()) {
            String base = resolve(id);
            if (base != null) routes.put(id, base);
        }
        for (Map.Entry<String,String> alias : custom.aliases.entrySet()) {
            String source = alias.getValue();
            if (stations.containsKey(source) || !custom.stations.containsKey(source)) continue;
            String base = resolve(alias.getKey());
            if (base == null) continue;
            String previous = routes.get(source);
            routes.put(source, previous == null || previous.equals(base) ? base : "");
        }
        Map<String,Integer> targetCounts = new HashMap<>();
        for (String target : routes.values()) {
            Integer n = targetCounts.get(target);
            targetCounts.put(target, n == null ? 1 : n + 1);
        }
        Map<String,List<Program>> output = new HashMap<>(stations);
        Map<String,String> names = new HashMap<>(aliases);
        for (Map.Entry<String,List<Program>> station : custom.stations.entrySet()) {
            String id = station.getKey(), target = routes.get(id);
            if (target == null || target.isEmpty() || (!stations.containsKey(id) && targetCounts.get(target) > 1))
                target = id;
            routes.put(id, target);
            if (!id.equals(target)) names.put(id, target);
            List<Program> original = stations.get(target), edited = orderedCustom(station.getValue());
            output.put(target, original == null ? edited : fillGaps(original, edited));
        }
        for (Map.Entry<String,String> alias : custom.aliases.entrySet()) {
            String target = routes.get(alias.getValue());
            if (target != null && (exact(alias.getKey()) == null || target.equals(exact(alias.getKey()))))
                names.put(alias.getKey(), target);
        }
        return new Guide(output, names, retained);
    }

    // First show starting strictly after t. A start time belongs to that new show.
    private static int after(List<Program> shows, long t) {
        int lo = 0, hi = shows.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (shows.get(mid).start <= t) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    public Program current(Channel channel, long now) {
        List<Program> shows = programs(channel);
        int index = after(shows, now) - 1;
        if (index < 0) return null;
        Program show = shows.get(index);
        return now < show.end ? show : null;
    }

    public Program next(Channel channel, long now) {
        List<Program> shows = programs(channel);
        int index = after(shows, now);
        return index == shows.size() ? null : shows.get(index);
    }
}
