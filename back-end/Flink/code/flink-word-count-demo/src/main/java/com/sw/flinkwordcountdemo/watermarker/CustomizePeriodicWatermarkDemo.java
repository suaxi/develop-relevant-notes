package com.sw.flinkwordcountdemo.watermarker;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.commons.lang3.time.DateFormatUtils;
import org.apache.flink.api.common.eventtime.*;
import org.apache.flink.shaded.jackson2.org.yaml.snakeyaml.events.Event;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.datastream.SingleOutputStreamOperator;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.windowing.ProcessWindowFunction;
import org.apache.flink.streaming.api.windowing.assigners.TumblingEventTimeWindows;
import org.apache.flink.streaming.api.windowing.time.Time;
import org.apache.flink.streaming.api.windowing.windows.TimeWindow;
import org.apache.flink.util.Collector;

import java.time.Duration;

/**
 * @author：suaxi
 * @date：2026/11/29 22:48
 */
public class CustomizePeriodicWatermarkDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        DataStreamSource<User> data = env.fromElements(
                new User("1001", "孙笑川", "001", 1L),
                new User("1002", "刘波", "001", 5L),
                new User("2001", "药水哥", "003", 2L),
                new User("3001", "乌萨奇", "004", 10L),
                new User("3002", "小八", "004", 7L)
        );

        // 1. 定义 watermark 策略
        WatermarkStrategy<User> userWatermarkStrategy = WatermarkStrategy
                // 自定义周期性水位线生成器
                .<User>forGenerator((ctx) -> new MyPeriodicWatermark(2000L))
                // 指定时间戳分配器
                .withTimestampAssigner(new SerializableTimestampAssigner<User>() {
                    @Override
                    public long extractTimestamp(User element, long recordTimestamp) {
                        return element.getTimestamp() * 1000L;
                    }
                });

        // 2. 指定 watermark 策略
        SingleOutputStreamOperator<User> userSingleOutputStreamOperator = data.assignTimestampsAndWatermarks(userWatermarkStrategy);

        userSingleOutputStreamOperator.keyBy(User::getClassNo)
                .window(TumblingEventTimeWindows.of(Time.seconds(2)))
                .process(new ProcessWindowFunction<User, Object, String, TimeWindow>() {
                    @Override
                    public void process(String s, ProcessWindowFunction<User, Object, String, TimeWindow>.Context context, Iterable<User> elements, Collector<Object> out) throws Exception {
                        long count = elements.spliterator().estimateSize();
                        String start = DateFormatUtils.format(context.window().getStart(), "yyyy-MM-dd HH:mm:ss.SSS");
                        String end = DateFormatUtils.format(context.window().getEnd(), "yyyy-MM-dd HH:mm:ss.SSS");
                        out.collect(String.format("%s窗口[%s - %s]包含%d条数据", s, start, end, count));
                    }
                })
                .print();
        env.execute();

        // 调用onEvent方法，当前最大时间戳为：9223372036854773807
        // 调用onEvent方法，当前最大时间戳为：9223372036854773807
        // 调用onEvent方法，当前最大时间戳为：9223372036854773807
        // 调用onEvent方法，当前最大时间戳为：9223372036854773807
        // 调用onEvent方法，当前最大时间戳为：9223372036854773807
        // 调用onPeriodicEmit，watermark = 9223372036854771806
        // 001窗口[1970-01-01 08:00:00.000 - 1970-01-01 08:00:02.000]包含1条数据
        // 003窗口[1970-01-01 08:00:02.000 - 1970-01-01 08:00:04.000]包含1条数据
        // 001窗口[1970-01-01 08:00:04.000 - 1970-01-01 08:00:06.000]包含1条数据
        // 004窗口[1970-01-01 08:00:06.000 - 1970-01-01 08:00:08.000]包含1条数据
        // 004窗口[1970-01-01 08:00:10.000 - 1970-01-01 08:00:12.000]包含1条数据
    }

    public static class MyPeriodicWatermark implements WatermarkGenerator<User> {

        private Long delayTimestamp;
        private Long maxTimestamp;

        public MyPeriodicWatermark(Long delayTimestamp) {
            this.delayTimestamp = delayTimestamp;
            this.maxTimestamp = Long.MIN_VALUE - delayTimestamp - 1;
        }

        @Override
        public void onEvent(User event, long eventTimestamp, WatermarkOutput output) {
            maxTimestamp = Math.max(eventTimestamp, maxTimestamp);
            System.out.println("调用onEvent方法，当前最大时间戳为：" + maxTimestamp);
        }

        @Override
        public void onPeriodicEmit(WatermarkOutput output) {
            output.emitWatermark(new Watermark(maxTimestamp - delayTimestamp - 1));
            System.out.println("调用onPeriodicEmit，watermark = " + (maxTimestamp - delayTimestamp - 1));
        }
    }
}
