package com.sw.flinkwordcountdemo.watermarker;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.commons.lang3.time.DateFormatUtils;
import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.api.common.typeinfo.Types;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.datastream.SingleOutputStreamOperator;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.windowing.ProcessWindowFunction;
import org.apache.flink.streaming.api.windowing.assigners.TumblingEventTimeWindows;
import org.apache.flink.streaming.api.windowing.time.Time;
import org.apache.flink.streaming.api.windowing.windows.TimeWindow;
import org.apache.flink.util.Collector;
import org.apache.flink.util.OutputTag;

import java.time.Duration;

/**
 * 使用侧流接收迟到数据 demo
 *
 * @author：suaxi
 * @date：2026/12/6 21:17
 */
public class WatermarkSideOutputLateDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1)
                .getConfig()
                .setAutoWatermarkInterval(50L);

        DataStreamSource<User> data = env.fromElements(
                new User("1001", "孙笑川", "001", 1L),
                new User("1002", "刘波", "001", 6L),
                new User("2001", "药水哥", "003", 3L),
                new User("2002", "冬泳怪鸽", "003", 4L),
                new User("3001", "乌萨奇", "004", 4L),
                new User("3002", "小八", "004", 7L)
        );

        WatermarkStrategy<User> wm = WatermarkStrategy
                .<User>forBoundedOutOfOrderness(Duration.ofMillis(200))
                .withTimestampAssigner(((element, recordTimestamp) -> element.getTimestamp() * 1000L));

        SingleOutputStreamOperator<User> userSingleOutputStreamOperator = data.assignTimestampsAndWatermarks(wm);

        // 定义侧流
        OutputTag<User> outputTag = new OutputTag<>("late-data", Types.POJO(User.class));

        SingleOutputStreamOperator<Object> process = userSingleOutputStreamOperator
                .map(user -> {
                    // 模拟迟到数据
                    Thread.sleep(500);
                    return user;
                })
                .keyBy(User::getClassNo)
                .window(TumblingEventTimeWindows.of(Time.milliseconds(200)))
                .allowedLateness(Time.milliseconds(100))
                .sideOutputLateData(outputTag)
                .process(new ProcessWindowFunction<User, Object, String, TimeWindow>() {
                    @Override
                    public void process(String s, ProcessWindowFunction<User, Object, String, TimeWindow>.Context context, Iterable<User> elements, Collector<Object> out) throws Exception {
                        long count = elements.spliterator().estimateSize();
                        String start = DateFormatUtils.format(context.window().getStart(), "yyyy-MM-dd HH:mm:ss.SSS");
                        String end = DateFormatUtils.format(context.window().getEnd(), "yyyy-MM-dd HH:mm:ss.SSS");
                        out.collect(String.format("%s窗口[%s - %s]包含%d条数据", s, start, end, count));
                    }
                });

        process.print();
        process.getSideOutput(outputTag).printToErr("侧流中接收的迟到数据");
        env.execute();

        // 001窗口[1970-01-01 08:00:01.000 - 1970-01-01 08:00:01.200]包含1条数据
        // 侧流中接收的迟到数据> User{id='2001', username='药水哥', classNo='003', money=null, timestamp=3}
        // 侧流中接收的迟到数据> User{id='2002', username='冬泳怪鸽', classNo='003', money=null, timestamp=4}
        // 侧流中接收的迟到数据> User{id='3001', username='乌萨奇', classNo='004', money=null, timestamp=4}
        // 001窗口[1970-01-01 08:00:06.000 - 1970-01-01 08:00:06.200]包含1条数据
        // 004窗口[1970-01-01 08:00:07.000 - 1970-01-01 08:00:07.200]包含1条数据
    }
}
