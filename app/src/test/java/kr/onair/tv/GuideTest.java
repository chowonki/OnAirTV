package kr.onair.tv;

import static org.junit.Assert.*;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import kr.onair.tv.Guide.Program;
import org.junit.Test;

public final class GuideTest {
    private static final String ID = "SBS.kr";
    private static final Channel SBS = new Channel("sbs", ID, "5", "SBS", "", false,
            Collections.emptyList());
    private static final long MIDNIGHT = 1797087600000L;

    private static Guide station(Program... programs) {
        return new Guide(Map.of(ID, List.of(programs)), Map.of("SBS", ID));
    }

    @Test public void shortOverrideOnlyReplacesItsTimeSlot() {
        Guide base = station(new Program(10, 50, "원래 편성", "설명"));
        Guide change = new Guide(Map.of("custom", List.of(new Program(20, 30, "특집", ""))),
                Map.of("SBS", "custom"));
        Guide merged = base.overlay(change);
        assertEquals("원래 편성", merged.current(SBS, 19).title);
        assertEquals("특집", merged.current(SBS, 20).title);
        assertEquals("설명", merged.current(SBS, 30).description);
        assertNull(merged.current(SBS, 50));
        assertEquals(3, merged.programs(SBS).size());
        assertEquals(1, base.programs(SBS).size());
    }

    @Test public void partialRefreshKeepsLaterShows() {
        long t = MIDNIGHT;
        Program later = new Program(t + 60, t + 120, "다음 방송", "줄거리");
        List<Program> old = List.of(new Program(t, t + 60, "취소", ""), later);
        List<Program> fresh = List.of(new Program(t, t + 60, "긴급 편성", ""));
        List<Program> merged = Listings.recoverWeek(old, fresh, "14", t);
        assertEquals("긴급 편성", merged.get(0).title);
        assertSame(later, merged.get(1));
        Guide restored = Listings.restore(station(fresh.get(0)), station(old.get(0), later), t);
        assertEquals("긴급 편성", restored.current(SBS, t).title);
        assertEquals("줄거리", restored.current(SBS, t + 60).description);
    }

    @Test public void differentEpisodesNeverShareDescriptions() {
        Guide guide = station(new Program(10, 20, "방송(12회)", ""));
        Guide other = station(new Program(10, 20, "방송(13회)", "다른 회차"));
        assertEquals("", guide.enrich(other).current(SBS, 15).description);
        Guide same = station(new Program(10, 20, "방송(12회)", "같은 회차"));
        assertEquals("같은 회차", guide.enrich(same).current(SBS, 15).description);
    }

    @Test public void stationNameWorksWhenDisplayNameIsCustomized() {
        Channel renamed = new Channel("custom", "", "5", "우리집", "", false,
                Collections.emptyList(), "SBS");
        Guide guide = station(new Program(10, 20, "뉴스", ""));
        assertEquals("뉴스", guide.current(renamed, 10).title);
    }
}
