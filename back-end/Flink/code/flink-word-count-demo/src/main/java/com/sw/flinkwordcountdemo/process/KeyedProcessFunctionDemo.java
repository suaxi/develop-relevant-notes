package com.sw.flinkwordcountdemo.process;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.streaming.api.TimerService;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.KeyedProcessFunction;
import org.apache.flink.util.Collector;

import java.time.Duration;

/**
 * @author：suaxi
 * @date：2026/12/12 22:39
 */
public class KeyedProcessFunctionDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        DataStream<User> data = env.socketTextStream("192.168.123.160", 8088)
                .map(line -> {
                    String[] fields = line.split(",");
                    return new User(fields[0], fields[1], fields[2], Long.parseLong(fields[3]));
                });

        data.
                assignTimestampsAndWatermarks(
                        WatermarkStrategy
                                .<User>forBoundedOutOfOrderness(Duration.ofSeconds(2))
                                .withTimestampAssigner((element, timestamp) -> element.getTimestamp() * 1000L)
                )
                .keyBy(User::getClassNo)
                .process(new KeyedProcessFunction<String, User, String>() {
                    @Override
                    public void processElement(User value, KeyedProcessFunction<String, User, String>.Context ctx, Collector<String> out) throws Exception {
                        String currentKey = ctx.getCurrentKey();
                        TimerService timerService = ctx.timerService();

                        // 1. 处理时间
                        long currentProcessingTime = timerService.currentProcessingTime();
                        timerService.registerProcessingTimeTimer(currentProcessingTime + 2000L);
                        System.out.printf("当前key = %s，时间 = %d，注册了一个3s后的定时器%n", currentKey, currentProcessingTime);

                        // 2. 事件时间
                        // Long currentEventTime = ctx.timestamp();
                        // timerService.registerEventTimeTimer(2000L);
                        // System.out.printf("当前key = %s，时间 = %d，注册了一个3s后的定时器%n", currentKey, currentEventTime);

                        // 获取 process 当前的 Watermark
                        long currentWatermark = timerService.currentWatermark();
                        System.out.printf("当前数据%s，当前 watermark：%d\n", value.toString(), currentWatermark);
                    }

                    @Override
                    public void onTimer(long timestamp, KeyedProcessFunction<String, User, String>.OnTimerContext ctx, Collector<String> out) throws Exception {
                        super.onTimer(timestamp, ctx, out);
                        String currentKey = ctx.getCurrentKey();
                        System.out.printf("当前%s在%d触发定时器\n", currentKey, timestamp);
                    }
                })
                .print();
        env.execute();

        // 处理时间
        // 当前key = 001，时间 = 1797088672336，注册了一个3s后的定时器
        // 当前数据User{id='1001', username='孙笑川', classNo='001', money=null, timestamp=1}，当前 watermark：-9223372036854775808
        // 当前001在1797088674336触发定时器
        // 当前key = 001，时间 = 1797088682035，注册了一个3s后的定时器
        // 当前数据User{id='1002', username='刘波', classNo='001', money=null, timestamp=5}，当前 watermark：-1001
        // 当前001在1797088684035触发定时器

        // 事件时间
        // 当前key = 001，时间 = 1000，注册了一个3s后的定时器
        // 当前数据User{id='1001', username='孙笑川', classNo='001', money=null, timestamp=1}，当前 watermark：-9223372036854775808
        // 当前key = 001，时间 = 5000，注册了一个3s后的定时器
        // 当前数据User{id='1002', username='刘波', classNo='001', money=null, timestamp=5}，当前 watermark：-1001
        // 当前001在2000触发定时器
    }
}
