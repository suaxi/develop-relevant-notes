package com.sw.flinkwordcountdemo.join;

import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.api.common.functions.JoinFunction;
import org.apache.flink.api.java.tuple.Tuple2;
import org.apache.flink.api.java.tuple.Tuple3;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.datastream.SingleOutputStreamOperator;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.windowing.assigners.TumblingEventTimeWindows;
import org.apache.flink.streaming.api.windowing.time.Time;

/**
 * 窗口联结 window join
 *
 * @author：suaxi
 * @date：2026/12/7 21:47
 */
public class WindowJoinDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);

        SingleOutputStreamOperator<Tuple2<String, Integer>> data1 = env.fromElements(
                Tuple2.of("a", 1),
                Tuple2.of("a", 3),
                Tuple2.of("b", 4),
                Tuple2.of("c", 2)
        ).assignTimestampsAndWatermarks(
                WatermarkStrategy
                        .<Tuple2<String, Integer>>forMonotonousTimestamps()
                        .withTimestampAssigner((value, timestamp) -> value.f1 * 1000L)
        );

        SingleOutputStreamOperator<Tuple3<String, Integer, Integer>> data2 = env.fromElements(
                Tuple3.of("a", 1, 5),
                Tuple3.of("a", 3, 8),
                Tuple3.of("a", 2, 6),
                Tuple3.of("b", 4, 6),
                Tuple3.of("c", 2, 3),
                Tuple3.of("c", 3, 5)
        ).assignTimestampsAndWatermarks(
                WatermarkStrategy
                        .<Tuple3<String, Integer, Integer>>forMonotonousTimestamps()
                        .withTimestampAssigner((value, timestamp) -> value.f1 * 1000L)
        );

        data1.join(data2)
                .where(item -> item.f0) // data1 keyBy
                .equalTo(item -> item.f0) // data2 keyBy
                .window(TumblingEventTimeWindows.of(Time.seconds(2)))
                .apply(new JoinFunction<Tuple2<String, Integer>, Tuple3<String, Integer, Integer>, String>() {
                    @Override
                    public String join(Tuple2<String, Integer> first, Tuple3<String, Integer, Integer> second) throws Exception {
                        return first + " join " + second;
                    }
                }).print();
        env.execute();

        // (a,1) join (a,1,5)
        // (c,2) join (c,2,3)
        // (c,2) join (c,3,5)
        // (a,3) join (a,3,8)
        // (a,3) join (a,2,6)
        // (b,4) join (b,4,6)
    }
}
