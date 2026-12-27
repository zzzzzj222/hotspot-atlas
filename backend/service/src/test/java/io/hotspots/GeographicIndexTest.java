package io.hotspots;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class GeographicIndexTest {
    @Test void mostSpecificPlacesWithSharedParents() {
        var title="中國浙江省杭州市西湖區、余杭区将举办展会";
        assertThat(GeographicIndex.match(title)).extracting("id")
                .containsExactly("cn-hangzhou-xihu","cn-hangzhou-yuhang");
        assertThat(GeographicIndex.grouped(title)).extracting("id")
                .containsExactlyInAnyOrder("cn-hangzhou-xihu","cn-hangzhou-yuhang","cn-hangzhou","cn-zhejiang","cn");
        assertThat(GeographicIndex.match("中国产业动态")).extracting("id").containsExactly("cn");
        assertThat(GeographicIndex.match("美國紐約與日本東京")).extracting("name").containsExactly("纽约","东京");
    }

    @Test void ambiguousNamesAndBylines() {
        assertThat(GeographicIndex.match("西湖区有新展览")).isEmpty();
        assertThat(GeographicIndex.match("江西南昌市西湖区")).extracting("id").containsExactly("cn-nanchang-xihu");
        assertThat(GeographicIndex.match("朝阳区")).isEmpty();
        assertThat(GeographicIndex.match("北京朝阳区")).extracting("id").containsExactly("cn-beijing-chaoyang");
        assertThat(GeographicIndex.match("双语课堂开讲 - 九江新闻网")).isEmpty();
        assertThat(GeographicIndex.match("浔阳区湖滨桃园小学开展校内赛课复盘-九江新闻网"))
                .extracting("name").containsExactly("浔阳区");
        assertThat(GeographicIndex.match("桃園市臨時停課")).extracting("name").containsExactly("桃园");
        assertThat(GeographicIndex.match("广州地标将盘活 ——凤凰网房产天津")).extracting("name").containsExactly("广州");
        assertThat(GeographicIndex.match("李四川在新北市就任")).extracting("name").containsExactly("新北");
        assertThat(GeographicIndex.match("未开封包装袋内发现异物")).isEmpty();
        assertThat(GeographicIndex.match("河南开封启动新项目")).extracting("name").containsExactly("开封");
        assertThat(GeographicIndex.match("全新工业机器人发布")).isEmpty();
    }
}
