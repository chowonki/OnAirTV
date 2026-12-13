package kr.onair.tv;

import android.content.Context;
import android.util.AtomicFile;
import android.util.JsonReader;
import android.util.JsonToken;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

import kr.onair.tv.Guide.Program;

public final class Listings {
    private Listings() {}

    private static final Pattern ATTR = Pattern.compile(
            "([a-zA-Z][a-zA-Z0-9_-]*)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s]+))");
    private static final Pattern STREAM = Pattern.compile("(?i)(?:https?|udp)://\\S+");
    private static final Pattern NUMBER = Pattern.compile("[0-9]{1,6}(?:[.-][0-9]{1,4})?");
    private static final int MB = 1024 * 1024;
    private static final TimeZone KOREA = TimeZone.getTimeZone("Asia/Seoul");

    private static String clean(String s) { return s == null ? "" : s.trim(); }
    private static String pick(String a, String b) { return clean(a).isEmpty() ? clean(b) : clean(a); }

    /** Accept gzip by content. Limit the inflated stream, not just the size on disk. */
    private static InputStream bounded(InputStream in, int limit) throws IOException {
        BufferedInputStream buffer = new BufferedInputStream(in);
        buffer.mark(2);
        boolean zipped = buffer.read() == 0x1f && buffer.read() == 0x8b;
        buffer.reset();
        return new FilterInputStream(zipped ? new GZIPInputStream(buffer) : buffer) {
            private int left = limit;
            private void use(int n) throws IOException {
                if (n > 0 && (left -= n) < 0) throw new IOException("파일 크기 제한을 초과했습니다.");
            }
            @Override public int read() throws IOException {
                int b = super.read();
                if (b >= 0) use(1);
                return b;
            }
            @Override public int read(byte[] b, int offset, int count) throws IOException {
                int n = super.read(b, offset, Math.min(count, left + 1));
                use(n);
                return n;
            }
        };
    }

    private static final class Item {
        String name = "", id = "", number = "", group = "", tvgName = "", legacyKey;
        boolean radio;
        final Set<String> urls = new LinkedHashSet<>();

        Item(String info) {
            int comma = -1;
            boolean quoted = false;
            for (int i = 0; i < info.length(); i++) {
                if (info.charAt(i) == '"') quoted = !quoted;
                if (!quoted && info.charAt(i) == ',') { comma = i; break; }
            }
            Map<String, String> attrs = new HashMap<>();
            Matcher m = ATTR.matcher(comma < 0 ? info : info.substring(0, comma));
            while (m.find()) {
                attrs.put(m.group(1).toLowerCase(Locale.ROOT),
                        pick(m.group(2), pick(m.group(3), m.group(4))));
            }
            id = clean(attrs.get("tvg-id"));
            number = pick(attrs.get("tvg-chno"), attrs.get("channel-number"));
            if (!NUMBER.matcher(number).matches()) number = "";
            group = clean(attrs.get("group-title"));
            String flag = attrs.get("radio");
            radio = "true".equalsIgnoreCase(flag) || "1".equals(flag);
            tvgName = clean(attrs.get("tvg-name"));
            name = pick(comma < 0 ? "" : info.substring(comma + 1), tvgName);
            if (!number.isEmpty() && name.startsWith(number + " ")) {
                name = name.substring(number.length()).trim();
            }
            if (id.length() > 512 || group.length() > 256 || name.length() > 512 || tvgName.length() > 512)
                throw new IllegalArgumentException();
        }
    }

    public static List<Channel> playlist(InputStream input) throws IOException {
        return playlist(input, Collections.emptyList());
    }

    // Match older SKB playlists without tvg-id by the full existing stream URI.
    // Their EXTINF duration/identifier is not the remote-control number.
    static List<Channel> playlist(InputStream input, List<Channel> known) throws IOException {
        Map<String, Channel> byUrl = new HashMap<>();
        for (Channel c : known) for (String url : c.urls) byUrl.put(url, c);
        Map<String, Item> map = new LinkedHashMap<>();
        Item item = new Item("");
        int entries = 0;
        try (InputStream raw = input; BufferedReader reader = new BufferedReader(
                new InputStreamReader(bounded(raw, 4 * MB), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.length() > 16384) throw new IOException("재생목록 항목이 너무 깁니다.");
                if (line.startsWith("\ufeff")) line = line.substring(1);
                line = line.trim();
                if (line.isEmpty()) continue;
                if (line.regionMatches(true, 0, "#EXTINF:", 0, 8)) {
                    item = new Item(line.substring(8));
                } else if (line.regionMatches(true, 0, "#EXTGRP:", 0, 8)) {
                    item.group = line.substring(8).trim();
                } else if (!line.startsWith("#")) {
                    if (STREAM.matcher(line).matches()) {
                        if (++entries > 10000) throw new IOException("채널 수 제한을 초과했습니다.");
                        Channel ref = byUrl.get(line);
                        if (ref != null && (item.id.isEmpty() || item.id.equals(ref.id))
                                && (item.number.isEmpty() || item.number.replaceFirst("^0+(?=[0-9])", "")
                                    .equals(ref.number.replaceFirst("^0+(?=[0-9])", "")))) {
                            // Previously, partially tagged rows were bookmarked by their URI.
                            if (item.id.isEmpty() != item.number.isEmpty())
                                item.legacyKey = "src:" + UUID.nameUUIDFromBytes(line.getBytes(StandardCharsets.UTF_8));
                            item.id = ref.id;
                            if (item.number.isEmpty()) item.number = ref.number;
                            item.radio |= ref.radio;
                            if (item.group.isEmpty()) item.group = ref.group;
                            if (item.name.isEmpty()) item.name = ref.name;
                        }
                        if (item.name.isEmpty()) item.name = pick(item.id, "채널 " + entries);
                        if (item.group.length() > 256) throw new IllegalArgumentException();
                        if (item.group.isEmpty()) item.group = item.radio ? "라디오" : "기타";
                        String key = (!item.id.isEmpty() && !item.number.isEmpty())
                                ? "tv:" + item.number + ":" + item.id
                                : "src:" + UUID.nameUUIDFromBytes(line.getBytes(StandardCharsets.UTF_8));
                        Item channel = map.get(key);
                        if (channel == null) { channel = item; map.put(key, channel); }
                        channel.urls.add(line);
                    }
                    item = new Item("");
                }
            }
        } catch (IllegalArgumentException bad) {
            throw new IOException("채널 정보를 읽을 수 없습니다.", bad);
        }
        if (map.isEmpty()) throw new IOException("재생할 수 있는 채널이 없습니다.");
        List<Channel> result = new ArrayList<>();
        for (Map.Entry<String,Item> row : map.entrySet()) {
            Item i = row.getValue();
            result.add(new Channel(i.legacyKey == null ? row.getKey() : i.legacyKey,
                    i.id, i.number, i.name, i.group, i.radio, new ArrayList<>(i.urls), i.tvgName));
        }
        return result;
    }

    private static final class Times {
        private final GregorianCalendar clock = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
        private static final Pattern TIME = Pattern.compile(
                "([0-9]{4})([0-9]{2})([0-9]{2})([0-9]{2})([0-9]{2})([0-9]{2})?\\s*(?:([+-])([0-9]{2}):?([0-9]{2})|Z|UTC|GMT|KST)?");
        Times() { clock.setLenient(false); }
        long parse(String text, boolean korean) {
            String value = clean(text);
            Matcher t = TIME.matcher(value);
            if (!t.matches()) return -1;
            int minutes = korean || value.endsWith("KST") ? 540 : 0;
            if (t.group(7) != null) {
                int hours = Integer.parseInt(t.group(8)), min = Integer.parseInt(t.group(9));
                if (hours > 14 || min > 59) return -1;
                minutes = ("-".equals(t.group(7)) ? -1 : 1) * (hours * 60 + min);
            }
            clock.clear();
            clock.set(Integer.parseInt(t.group(1)), Integer.parseInt(t.group(2)) - 1,
                    Integer.parseInt(t.group(3)), Integer.parseInt(t.group(4)),
                    Integer.parseInt(t.group(5)), t.group(6) == null ? 0 : Integer.parseInt(t.group(6)));
            try { return clock.getTimeInMillis() - minutes * 60000L; }
            catch (IllegalArgumentException malformed) { return -1; }
        }
    }

    public static Guide xmltv(InputStream input) throws IOException {
        return xmltv(input, null);
    }

    static Guide xmltv(InputStream input, Set<String> allowed) throws IOException {
        Map<String, List<Program>> shows = new HashMap<>();
        Map<String, String> aliases = new HashMap<>();
        Times times = new Times();
        int count = 0;
        try (InputStream raw = input; InputStream stream = bounded(raw, 48 * MB)) {
            XmlPullParser xml = Xml.newPullParser();
            if (xml.getFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL)) {
                xml.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false);
            }
            xml.setInput(stream, null);
            String id = "", title = "", desc = "", category = "", rating = "";
            String cast = "", episode = "", subtitle = "", field = "";
            long start = -1, end = -1;
            for (int event = xml.getEventType(); event != XmlPullParser.END_DOCUMENT; event = xml.next()) {
                if (xml.getDepth() > 24) throw new IOException("편성표 XML 구조가 너무 복잡합니다.");
                String tag = xml.getName();
                if (event == XmlPullParser.START_TAG) {
                    if (xml.getDepth() == 1 && !"tv".equals(tag)) throw new IOException("XMLTV 형식이 아닙니다.");
                    if (xml.getDepth() == 2) {
                        start = end = -1;
                        id = title = desc = category = rating = cast = episode = subtitle = field = "";
                        if ("programme".equals(tag)) {
                            id = clean(xml.getAttributeValue(null,"channel"));
                            if (allowed != null && !allowed.contains(id)) { id = ""; continue; }
                            start = times.parse(xml.getAttributeValue(null,"start"), false);
                            end = times.parse(xml.getAttributeValue(null,"stop"), false);
                        } else if ("channel".equals(tag)) {
                            id = clean(xml.getAttributeValue(null,"id"));
                            if (allowed != null && !allowed.contains(id)) { id = ""; continue; }
                        }
                        if (id.length() > 512) throw new IOException("채널 ID가 너무 깁니다.");
                    } else if (xml.getDepth() == 3 && !id.isEmpty()) {
                        field = tag;
                        if ("display-name".equals(tag)) {
                            String alias = xml.nextText().trim();
                            if (!alias.isEmpty() && alias.length() <= 512) {
                                String previous = aliases.get(alias);
                                if (previous != null && !previous.equals(id)) aliases.put(alias, "");
                                else if (aliases.size() < 30000) aliases.put(alias, id);
                            }
                        } else if ("title".equals(tag) && title.isEmpty()) {
                            title = xml.nextText().trim();
                        } else if ("desc".equals(tag) && desc.isEmpty()) {
                            desc = xml.nextText().trim();
                        } else if ("category".equals(tag) && category.isEmpty()) {
                            category = xml.nextText().trim();
                        } else if ("sub-title".equals(tag) && subtitle.isEmpty()) {
                            subtitle = xml.nextText().trim();
                        } else if ("episode-num".equals(tag) && episode.isEmpty() &&
                                ("onscreen".equals(xml.getAttributeValue(null,"system")) ||
                                 xml.getAttributeValue(null,"system") == null)) {
                            episode = xml.nextText().trim();
                        }
                    } else if (xml.getDepth() == 4 && !id.isEmpty()) {
                        if ("rating".equals(field) && "value".equals(tag) && rating.isEmpty())
                            rating = xml.nextText().trim();
                        else if ("credits".equals(field) && "actor".equals(tag) && cast.length() < 1024) {
                            String actor = xml.nextText().trim();
                            if (!actor.isEmpty()) cast += (cast.isEmpty() ? "" : ", ") + actor;
                        }
                    }
                } else if (event == XmlPullParser.END_TAG && xml.getDepth() == 2 && "programme".equals(tag)
                        && !id.isEmpty() && !title.isEmpty() && start >= 0 && (end < 0 || end > start)) {
                    if (++count > 100000 || title.length() > 1024 || desc.length() > 16384
                            || category.length() > 512 || rating.length() > 128 || cast.length() > 4096
                            || episode.length() > 128 || subtitle.length() > 1024)
                        throw new IOException("편성표가 너무 큽니다.");
                    List<Program> list = shows.get(id);
                    if (list == null) { list = new ArrayList<>(); shows.put(id, list); }
                    list.add(new Program(start, end, title, desc, category, rating, cast, episode, subtitle));
                }
            }
        } catch (XmlPullParserException | RuntimeException e) {
            throw new IOException("XMLTV 편성표를 읽을 수 없습니다.", e);
        }
        // XMLTV allows an omitted stop time. Only infer it when a later start is available.
        for (List<Program> list : shows.values()) {
            Collections.sort(list, (a,b) -> Long.compare(a.start, b.start));
            int valid = 0;
            for (int i = 0; i < list.size(); i++) {
                Program p = list.get(i);
                if (p.end < 0) {
                    if (i + 1 == list.size() || list.get(i + 1).start <= p.start) continue;
                    p = new Program(p.start, list.get(i + 1).start, p.title, p.description,
                            p.category, p.rating, p.cast, p.episode, p.subtitle);
                }
                list.set(valid++, p);
            }
            list.subList(valid, list.size()).clear();
        }
        aliases.values().removeAll(Collections.singleton(""));
        Guide result = new Guide(shows, aliases);
        if (result.size() == 0) throw new IOException("편성 정보가 없습니다.");
        return result;
    }

    // B tv's public weekly guide uses service IDs, not remote-control numbers.
    private static final String[][] SERVICES = {
        {"570", "YTN.kr"},
        {"340", "CJ.온스타일플러스.kr"},
        {"323", "롯데홈쇼핑.kr"},
        {"14", "SBS.kr"},
        {"324", "CJ.온스타일.kr"},
        {"12", "KBS2.kr"},
        {"321", "현대홈쇼핑.kr"},
        {"11", "KBS1.kr"},
        {"320", "GS.SHOP.kr"},
        {"13", "MBC.kr"},
        {"327", "홈&쇼핑.kr"},
        {"322", "NS홈쇼핑.kr"},
        {"240", "JTBC.kr"},
        {"345", "SK.stoa.kr"},
        {"339", "신세계쇼핑.kr"},
        {"332", "공영쇼핑.kr"},
        {"333", "KT알파쇼핑.kr"},
        {"70", "OBS.kr"},
        {"336", "쇼핑엔티.kr"},
        {"343", "GS.MY.SHOP.kr"},
        {"344", "LOTTE.OneTV.kr"},
        {"341", "NS.SHOP+.kr"},
        {"337", "현대홈쇼핑+Shop.kr"},
        {"259", "JTBC4.kr"},
        {"898", "더.라이프.kr"},
        {"187", "OCN.Movies.kr"},
        {"178", "OCN.kr"},
        {"179", "OCN.Movies2.kr"},
        {"192", "스크린.kr"},
        {"193", "CINEF.kr"},
        {"455", "시네마천국.kr"},
        {"63", "EBS2.kr"},
        {"866", "TheLife2.kr"},
        {"910", "UMAX.kr"},
        {"888", "UXN.kr"},
        {"879", "UHD.DreamTV.kr"},
        {"878", "ASIA.UHD.kr"},
        {"909", "SBS.NEX.kr"},
        {"890", "InUltra.kr"},
        {"134", "SPOTV.Golf.Plus.kr"},
        {"127", "JTBC.Golf.kr"},
        {"133", "SBS.Golf.kr"},
        {"424", "SPOTV2.kr"},
        {"131", "MBC.SPORTS+.kr"},
        {"130", "SBS.Sports.kr"},
        {"132", "KBS.N.Sports.kr"},
        {"125", "SPOTV.kr"},
        {"139", "SPOTV.Prime+(유료).kr"},
        {"136", "SPOTV.Prime(유료).kr"},
        {"342", "W쇼핑.kr"}
    };

    private static final int CACHE_VERSION = 0x42545632;

    // Older releases could save just one row for a channel on a partial download.
    // Do not hide usable packaged data for the entire lifetime of that cache.
    static boolean needsFallback(Guide stored, long now) {
        for (String[] station : SERVICES) {
            if ("890".equals(station[0]) && now >= IN_ULTRA_END) continue;
            List<Program> shows = stored.stations.get(station[1]);
            if (shows == null) return true;
            long through = now;
            for (Program p : shows) {
                if (p.start > through) return true;
                through = Math.max(through, p.end);
            }
            long horizon = now + DAY;
            if ("890".equals(station[0])) horizon = Math.min(horizon, IN_ULTRA_END);
            if (through < horizon) return true;
        }
        return false;
    }

    static Guide restore(Guide stored, Guide bundled, long now) {
        if (stored.size() == 0) return bundled;
        long midnight = now - (now + 9L * 3600000) % DAY;
        Map<String,List<Program>> rows = new HashMap<>(stored.stations);
        Map<String,String> names = new HashMap<>(bundled.aliases);
        names.putAll(stored.aliases);
        for (String[] station : SERVICES) {
            String id = station[1];
            List<Program> spare = thisWeek(bundled.stations.get(id), station[0], midnight);
            if (spare.isEmpty()) continue;
            List<Program> recent = stored.stations.get(id);
            rows.put(id, recent == null ? spare : Guide.fillGaps(spare, recent));
        }
        return new Guide(rows, names, stored.retainedChannels());
    }
    private static AtomicFile cache(Context context) {
        return new AtomicFile(new File(context.getFilesDir(), "btv-guide-v2.dat"));
    }

    public static boolean shouldRefresh(Context context) {
        long age = System.currentTimeMillis() - cache(context).getBaseFile().lastModified();
        return age < 0 || age > (new File(context.getFilesDir(), "btv-retry").exists()
                ? 30 * 60000L : 12 * 3600000L);
    }

    public static synchronized Guide cached(Context context) {
        AtomicFile file = cache(context);
        Guide result = readCache(file);
        if (result == Guide.EMPTY && file.getBaseFile().exists())
            file.getBaseFile().setLastModified(0L);
        return result;
    }

    private static Guide readCache(AtomicFile file) {
        Map<String,List<Program>> map = new HashMap<>();
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(file.openRead()))) {
            if (in.readInt() != CACHE_VERSION) return Guide.EMPTY;
            int retained = in.readInt();
            int aliasCount = in.readInt();
            if (aliasCount < 0 || aliasCount > 30000) return Guide.EMPTY;
            Map<String,String> aliases = new HashMap<>();
            for (int k = 0; k < aliasCount; k++) aliases.put(in.readUTF(), in.readUTF());
            int stations = in.readInt();
            if (stations <= 0 || stations > SERVICES.length) return Guide.EMPTY;
            for (int i = 0; i < stations; i++) {
                String id = in.readUTF();
                int count = in.readInt();
                if (count <= 0 || count > 4096) return Guide.EMPTY;
                List<Program> series = new ArrayList<>(count);
                long lastEnd = -1;
                for (int j = 0; j < count; j++) {
                    long start = in.readLong(), end = in.readLong();
                    if (start < lastEnd || start >= end) return Guide.EMPTY;
                    series.add(new Program(start, end, in.readUTF(), in.readUTF(), in.readUTF(),
                            in.readUTF(), in.readUTF(), in.readUTF(), in.readUTF()));
                    lastEnd = end;
                }
                map.put(id, series);
            }
            if (in.read() != -1) return Guide.EMPTY;
            return new Guide(map, aliases, retained);
        } catch (IOException | RuntimeException badCache) {
            return Guide.EMPTY;
        }
    }

    private static synchronized void save(Context context, Guide guide) throws IOException {
        AtomicFile file = cache(context);
        FileOutputStream raw = file.startWrite();
        try {
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(raw));
            out.writeInt(CACHE_VERSION);
            out.writeInt(guide.retainedChannels());
            out.writeInt(guide.aliases.size());
            for (Map.Entry<String,String> alias : guide.aliases.entrySet()) {
                out.writeUTF(alias.getKey());
                out.writeUTF(alias.getValue());
            }
            out.writeInt(guide.stations.size());
            for (Map.Entry<String,List<Program>> entry : guide.stations.entrySet()) {
                out.writeUTF(entry.getKey());
                out.writeInt(entry.getValue().size());
                for (Program show : entry.getValue()) {
                    out.writeLong(show.start);
                    out.writeLong(show.end);
                    out.writeUTF(show.title);
                    out.writeUTF(show.description);
                    out.writeUTF(show.category);
                    out.writeUTF(show.rating);
                    out.writeUTF(show.cast);
                    out.writeUTF(show.episode);
                    out.writeUTF(show.subtitle);
                }
            }
            out.flush();
            file.finishWrite(raw);
        } catch (IOException | RuntimeException failure) {
            file.failWrite(raw);
            throw failure;
        }
    }

    private static String field(JsonReader reader) throws IOException {
        if (reader.peek() == JsonToken.NULL) { reader.nextNull(); return ""; }
        return reader.nextString().trim();
    }

    static List<Program> week(InputStream input, String service, String day) throws IOException {
        List<Program> result = new ArrayList<>();
        Times times = new Times();
        boolean includesToday = false;
        try (InputStream raw = input; JsonReader reader = new JsonReader(
                new InputStreamReader(bounded(raw, 2 * MB), StandardCharsets.UTF_8))) {
            reader.beginObject();
            while (reader.hasNext()) {
                if (!"result".equals(reader.nextName())) { reader.skipValue(); continue; }
                reader.beginObject();
                while (reader.hasNext()) {
                    if (!"chnlFrmtInfoList".equals(reader.nextName())) { reader.skipValue(); continue; }
                    reader.beginArray();
                    while (reader.hasNext()) {
                        String id = "", start = "", end = "", title = "", desc = "", rating = "";
                        boolean hidden = false;
                        reader.beginObject();
                        while (reader.hasNext()) {
                            switch (reader.nextName()) {
                                case "idSvc": id = field(reader); break;
                                case "dtEventStart": start = field(reader); break;
                                case "dtEventEnd": end = field(reader); break;
                                case "nmTitle": title = field(reader); break;
                                case "nmSynop": desc = field(reader); break;
                                case "cdRating": rating = field(reader); break;
                                case "dispYn": hidden |= "N".equals(field(reader)); break;
                                case "delYn": hidden |= "Y".equals(field(reader)); break;
                                default: reader.skipValue();
                            }
                        }
                        reader.endObject();
                        if (!service.equals(id) || hidden) continue;
                        if ("890".equals(service) && start.compareTo("20261217000000") >= 0) continue;
                        long from = times.parse(start, true), to = times.parse(end, true);
                        if (from < 0 || to <= from || title.isEmpty() || title.length() > 1024
                                || desc.length() > 16384 || result.size() >= 4000) throw new IOException("편성 데이터 오류");
                        if (rating.length() > 32) rating = "";
                        result.add(new Program(from, to, title, desc, "", rating, "", "", ""));
                        includesToday |= start.startsWith(day);
                    }
                    reader.endArray();
                }
                reader.endObject();
            }
            reader.endObject();
        }
        if (!includesToday) throw new IOException("오늘의 편성이 없습니다.");
        Collections.sort(result, (a,b) -> Long.compare(a.start, b.start));
        for (int i = 1; i < result.size(); i++) {
            if (result.get(i-1).end > result.get(i).start) throw new IOException("방송 시간이 겹칩니다.");
        }
        return result;
    }

    private static List<Program> download(String service, String day) throws IOException {
        URL url = new URL("https://www.bworld.co.kr/services/live-schedule/btv-channel/"
                + "week-frmt-list?gubun=week&stdDt=" + day + "&idSvc=" + service);
        HttpURLConnection http = (HttpURLConnection) url.openConnection();
        try {
            http.setConnectTimeout(5000);
            http.setReadTimeout(8000);
            http.setRequestProperty("Accept", "application/json");
            http.setRequestProperty("User-Agent", "Mozilla/5.0 (Android TV) OnAir/1.3");
            if (http.getResponseCode() != 200) throw new IOException("편성표 수신 오류");
            return week(http.getInputStream(), service, day);
        } finally {
            http.disconnect();
        }
    }

    private static Guide supplement(Set<String> ids) throws IOException {
        HttpURLConnection http = (HttpURLConnection)new URL(
                "https://epgshare01.online/epgshare01/epg_ripper_KR1.xml.gz").openConnection();
        try {
            http.setConnectTimeout(5500);
            http.setReadTimeout(12000);
            http.setRequestProperty("Accept-Encoding","identity");
            http.setRequestProperty("User-Agent","OnAirTV/1.3 (Android TV; XMLTV)");
            if (http.getResponseCode() != 200) throw new IOException("보조 편성표 수신 오류");
            return xmltv(http.getInputStream(), ids);
        } finally {
            http.disconnect();
        }
    }

    private static final long DAY = 86400000L;
    private static final long IN_ULTRA_END = new Times().parse("20261217000000", true);

    // Keep only this week's broadcasts, including a show already on air at midnight.
    private static List<Program> thisWeek(List<Program> programs, String service, long midnight) {
        List<Program> result = new ArrayList<>();
        if (programs == null) return result;
        long cutoff = "890".equals(service) ? IN_ULTRA_END : Long.MAX_VALUE;
        if (midnight >= cutoff) return result;
        for (Program p : programs) {
            if (p.start >= cutoff || p.start >= midnight + 7 * DAY) break;
            if (p.end <= midnight || p.start < midnight - DAY) continue;
            result.add(p.slice(p.start, Math.min(cutoff, p.end)));
        }
        return result;
    }

    static List<Program> recoverWeek(List<Program> old, List<Program> fresh, String service, long midnight) {
        List<Program> current = thisWeek(fresh, service, midnight);
        List<Program> previous = thisWeek(old, service, midnight);
        if (current.isEmpty()) return previous;
        if (previous.isEmpty()) return current;
        // A replacement beginning at midnight can leave a clipped piece entirely
        // on the previous day. It has no place in the new week's listings.
        List<Program> result = Guide.fillGaps(previous, current);
        while (!result.isEmpty() && result.get(0).end <= midnight) result.remove(0);
        return result;
    }

    /** Run off the UI thread. Keep previous broadcasts for channels that fail individually. */
    public static Guide refresh(Context context, Guide baseline) throws IOException {
        SimpleDateFormat date = new SimpleDateFormat("yyyyMMdd", Locale.US);
        date.setTimeZone(KOREA);
        String day = date.format(new Date());
        long midnight = new Times().parse(day + "000000", true);
        Map<String,List<Program>> merged = new HashMap<>();
        int successes = 0, failures = 0;
        for (String[] station : SERVICES) {
            String service = station[0], id = station[1];
            if ("890".equals(service) && day.compareTo("20261217") >= 0) continue;
            List<Program> old = baseline == null ? null : baseline.stations.get(id);
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            try {
                List<Program> fresh = download(service, day);
                List<Program> recovered = recoverWeek(old, fresh, service, midnight);
                if (recovered.size() > fresh.size()) {
                    // A normal overnight carry is not a partial failure.
                    int today = 0;
                    for (Program p : recovered) if (p.start >= midnight) today++;
                    if (today > fresh.size()) failures++;
                }
                merged.put(id, recovered);
                successes++;
            } catch (IOException | RuntimeException unavailable) {
                if (old != null) merged.put(id, thisWeek(old, service, midnight));
                failures++;
                if (successes == 0 && failures >= 4 &&
                        (unavailable instanceof java.net.UnknownHostException ||
                         unavailable instanceof java.net.NoRouteToHostException)) break;
            }
            try { Thread.sleep(250); }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException();
            }
        }
        if (successes == 0) throw new IOException("편성표를 내려받지 못했습니다. 인터넷 연결을 확인해 주세요.");
        Guide update = new Guide(merged, baseline == null ? Collections.emptyMap() : baseline.aliases, failures);
        if (baseline != null) update = update.enrich(baseline);
        boolean retry = failures > 0;
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
        try {
            update = update.enrich(supplement(merged.keySet()));
        } catch (IOException | RuntimeException noExtra) {
            retry = true; // The main B tv schedule is still usable.
        }
        save(context, update);
        File flag = new File(context.getFilesDir(), "btv-retry");
        if (retry) flag.createNewFile(); else flag.delete();
        return update;
    }
}
