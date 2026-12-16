package com.sw.flinkwordcountdemo.state;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.api.common.state.ReducingState;
import org.apache.flink.api.common.state.ReducingStateDescriptor;
import org.apache.flink.api.common.typeinfo.Types;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.KeyedProcessFunction;
import org.apache.flink.util.Collector;

import java.time.Duration;

/**
 * @author：suaxi
 * @date：2026/12/16 22:23
 */
public class KeyedReducingStateDemo {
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
                    ReducingState<Integer> state;

                    @Override
                    public void open(Configuration parameters) throws Exception {
                        super.open(parameters);

                        // 定义状态描述器
                        ReducingStateDescriptor<Integer> stateDescriptor = new ReducingStateDescriptor<>("reducing-state", Integer::sum, Types.INT);

                        // 2. 初始化状态
                        state = this.getRuntimeContext().getReducingState(stateDescriptor);
                    }

                    @Override
                    public void processElement(User value, KeyedProcessFunction<String, User, String>.Context ctx, Collector<String> out) throws Exception {
                        Integer totalMoney = state.get() == null ? 0 : state.get();
                        Integer money = value.getMoney();
                        out.collect(String.format("%s班收了%d元班费", ctx.getCurrentKey(), totalMoney + value.getMoney()));

                        // 4. 更新状态
                        state.add(money);
                    }
                })
                .print();
        env.execute();

        // 1001班收了20元班费
        // 1001班收了23元班费
        // 1002班收了8元班费
    }
}
