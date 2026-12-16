package com.sw.flinkwordcountdemo.state;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.api.common.state.MapState;
import org.apache.flink.api.common.state.MapStateDescriptor;
import org.apache.flink.api.common.typeinfo.Types;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.KeyedProcessFunction;
import org.apache.flink.util.Collector;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * @author：suaxi
 * @date：2026/12/16 21:47
 */
public class KeyedMapStateDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        DataStream<User> data = env.socketTextStream("192.168.123.160", 8088)
                .map(line -> {
                    String[] fields = line.split(",");
                    return new User(fields[0], fields[1], fields[2], Long.valueOf(fields[3]));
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
                    MapState<String, List<User>> state;

                    @Override
                    public void open(Configuration parameters) throws Exception {
                        super.open(parameters);

                        // 定义状态描述器
                        MapStateDescriptor<String, List<User>> stateDescriptor = new MapStateDescriptor<>("map-state", Types.STRING, Types.LIST(Types.POJO(User.class)));

                        // 2. 初始化状态
                        state = this.getRuntimeContext().getMapState(stateDescriptor);
                    }

                    @Override
                    public void processElement(User value, KeyedProcessFunction<String, User, String>.Context ctx, Collector<String> out) throws Exception {
                        String currentKey = ctx.getCurrentKey();
                        // 3. 获取状态
                        List<User> userList = state.get(currentKey);
                        if (userList == null || userList.isEmpty()) {
                            userList = new ArrayList<>();
                        }
                        userList.add(value);

                        out.collect(String.format("%s班已到校的学生有：%s %d人", currentKey, userList.stream().map(User::getUsername).collect(Collectors.joining("，")), userList.size()));

                        // 4. 更新状态
                        state.put(currentKey, userList);
                    }
                })
                .print();
        env.execute();

        // 1001班已到校的学生有：孙笑川 1人
        // 100班已到校的学生有：刘波 1人
        // 1001班已到校的学生有：孙笑川，药水哥 2人
    }
}
