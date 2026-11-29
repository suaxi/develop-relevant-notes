package com.sw.flinkwordcountdemo.watermarker;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.commons.lang3.time.DateFormatUtils;
import org.apache.flink.api.common.eventtime.SerializableTimestampAssigner;
import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.datastream.SingleOutputStreamOperator;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.windowing.ProcessWindowFunction;
import org.apache.flink.streaming.api.windowing.assigners.TumblingEventTimeWindows;
import org.apache.flink.streaming.api.windowing.time.Time;
import org.apache.flink.streaming.api.windowing.windows.TimeWindow;
import org.apache.flink.util.Collector;

/**
 * @author：suaxi
 * @date：2026/11/29 15:18
 */
public class MonoWatermarkDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        DataStreamSource<User> data = env.fromElements(
                new User("1001", "孙笑川", "001", 1L),
                new User("1002", "刘波", "001", 2L),
                new User("2001", "药水哥", "003", 3L),
                new User("3001", "乌萨奇", "004", 4L),
                new User("3002", "小八", "004", 5L)
        );

        // 1. 定义 watermark 策略
        WatermarkStrategy<User> userWatermarkStrategy = WatermarkStrategy
                // 升序 watermark
                .<User>forMonotonousTimestamps()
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

        // 001窗口[1970-01-01 08:00:00.000 - 1970-01-01 08:00:02.000]包含1条数据
        // 001窗口[1970-01-01 08:00:02.000 - 1970-01-01 08:00:04.000]包含1条数据
        // 003窗口[1970-01-01 08:00:02.000 - 1970-01-01 08:00:04.000]包含1条数据
        // 004窗口[1970-01-01 08:00:04.000 - 1970-01-01 08:00:06.000]包含2条数据
    }
}
