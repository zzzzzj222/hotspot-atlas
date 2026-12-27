package io.hotspots;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static io.hotspots.HeatIndex.single;

class HeatIndexTest {
    private static final long HOUR = Duration.ofHours(1).toMillis();

    @Test void comparesEquivalentMediaGrowthRatesAndNeverInventsAMissingBaseline() {
        for (int minutes : List.of(15,30,60)) {
            var media = single("coverage",10,(long)minutes / 15,minutes,3,false,0);
            assertThat(media.reach()).isEqualTo(30);
            assertThat(media.growth()).isEqualTo(12.5);
            assertThat(media.persistence()).isEqualTo(10);
            assertThat(media.score()).isEqualTo(67.5);
            assertThat(media.trend()).isEqualTo("rising");
        }
        var gap = single("coverage",10,5L,0,0,false,0);
        assertThat(gap.growth()).isZero();
        assertThat(gap.trend()).isEqualTo("unknown");
        var first = single("views",100000,null,0,0,true,0);
        assertThat(first.reach()).isEqualTo(30);
        assertThat(first.growth()).isZero();
        assertThat(first.trend()).isEqualTo("new");
    }

    @Test void smallDailyBaselinesAndTimeOnlyReportsCannotCreateBursts() {
        assertThat(single("views",102,100L,0,1,false,0).growth()).isEqualTo(0.5);
        assertThat(single("views",2000,1000L,0,1,false,0).trend()).isEqualTo("rising");
        assertThat(single("views",15000,5000L,0,1,false,0).growth()).isEqualTo(12.5);
        var promotion = single("rank",2,8L,0,1,false,0);
        assertThat(promotion.growth()).isEqualTo(20);
        assertThat(promotion.trend()).isEqualTo("surging");
        var report = single("recent",1,null,0,50,false,0);
        assertThat(report.score()).isEqualTo(15);
        assertThat(report.persistence()).isZero();
        assertThat(report.trend()).isEqualTo("unknown");
    }

    @Test void oldPeaksLoseWeightEvenIfAnotherSourceHasJustReportedTheStory() {
        var fresh = single("coverage",10,8L,60,3,false,0);
        var twelve = single("coverage",10,8L,60,3,false,12*HOUR);
        var day = single("coverage",10,8L,60,3,false,24*HOUR);
        assertThat(fresh.score()).isEqualTo(80);
        assertThat(twelve.freshness()).isEqualTo(7.5);
        assertThat(day.reach()).isEqualTo(15);
        assertThat(day.growth()).isEqualTo(12.5);
        assertThat(day.persistence()).isEqualTo(5);
        assertThat(day.trend()).isEqualTo("rising");
        var bulletin = single("recent",1,null,0,0,true,0);
        var event = HeatIndex.combined(List.of(new HeatIndex.Evidence(0,day),
                new HeatIndex.Evidence(24*HOUR,bulletin)),24*HOUR);
        assertThat(event.spread()).isEqualTo(5);
        assertThat(event.freshness()).isEqualTo(15);
        assertThat(event.score()).isEqualTo(52.5);
        assertThat(event.trend()).isEqualTo("rising");
    }

    @Test void crossSourceTrendUsesEvidenceBeforeRoundingInsteadOfTheLeadHeadline() {
        var fresh = new HeatIndex.Evidence(0,single("rank",1,null,0,0,true,0));
        var flat = new HeatIndex.Evidence(0,single("views",5000,0L,0,1,false,0));
        var tinyGain = new HeatIndex.Evidence(0,single("views",100001,1L,0,1,false,0));
        assertThat(HeatIndex.combined(List.of(fresh,flat),0).trend()).isEqualTo("steady");
        assertThat(tinyGain.heat().growth()).isZero();
        assertThat(HeatIndex.combined(List.of(fresh,tinyGain),0).trend()).isEqualTo("rising");
    }
}
