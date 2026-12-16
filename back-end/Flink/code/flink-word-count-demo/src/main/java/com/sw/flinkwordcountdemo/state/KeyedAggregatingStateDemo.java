package com.sw.flinkwordcountdemo.state;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.api.common.functions.AggregateFunction;
import org.apache.flink.api.common.state.AggregatingState;
import org.apache.flink.api.common.state.AggregatingStateDescriptor;
import org.apache.flink.api.common.typeinfo.Types;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.KeyedProcessFunction;
import org.apache.flink.util.Collector;

import java.time.Duration;

/**
 * @author：suaxi
 * @date：2026/12/16 22:34
 */
public class KeyedAggregatingStateDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        DataStream<User> data = env.socketTextStream("192.168.123.160", 8088)
                .map(line -> {
                    String[] fields = line.split(",");
                    return new User(fields[0], fields[1], fields[2], Integer.valueOf(fields[3]), Long.valueOf(fields[4]));
                })
                .assignTimestampsAndWatermarks(
                        WatermarkStrategy
                                .<User>forBoundedOutOfOrderness(Duration.ofSeconds(3))
                                .withTimestampAssigner((element, timestamp) -> element.getTimestamp() * 1000L)
                );

        data
                .keyBy(User::getClassNo)
                .process(new KeyedProcessFunction<String, User, String>() {

                    // 1. 定义状态
                    AggregatingState<Integer, Integer> state;

                    @Override
                    public void open(Configuration parameters) throws Exception {
                        super.open(parameters);

                        // 定义状态描述器
                        AggregatingStateDescriptor<Integer, Integer, Integer> stateDescriptor = new AggregatingStateDescriptor<>(
                                "aggregating-state",
                                new AggregateFunction<Integer, Integer, Integer>() {
                                    @Override
                                    public Integer createAccumulator() {
                                        return 0;
                                    }

                                    @Override
                                    public Integer add(Integer value, Integer accumulator) {
                                        return value + accumulator;
                                    }

                                    @Override
                                    public Integer getResult(Integer accumulator) {
                                        return accumulator;
                                    }

                                    @Override
                                    public Integer merge(Integer a, Integer b) {
                                        return 0;
                                    }
                                },
                                Types.INT);

                        // 2. 初始化状态
                        state = this.getRuntimeContext().getAggregatingState(stateDescriptor);
                    }

                    @Override
                    public void processElement(User value, KeyedProcessFunction<String, User, String>.Context ctx, Collector<String> out) throws Exception {
                        out.collect(String.format("%s班收了%d元班费", ctx.getCurrentKey(), state.get()));

                        // 4. 更新状态
                        state.add(value.getMoney());
                    }
                })
                .print();
        env.execute();

        // 1001班收了5元班费
        // 1001班收了8元班费
        // 1002班收了8元班费
        // 1001班收了10元班费
        // 1002班收了9元班费
    }
}
