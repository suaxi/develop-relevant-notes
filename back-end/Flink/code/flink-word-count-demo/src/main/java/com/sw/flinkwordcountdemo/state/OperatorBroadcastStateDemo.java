package com.sw.flinkwordcountdemo.state;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.flink.api.common.state.BroadcastState;
import org.apache.flink.api.common.state.MapStateDescriptor;
import org.apache.flink.api.common.state.ReadOnlyBroadcastState;
import org.apache.flink.api.common.typeinfo.Types;
import org.apache.flink.streaming.api.datastream.BroadcastConnectedStream;
import org.apache.flink.streaming.api.datastream.BroadcastStream;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.co.BroadcastProcessFunction;
import org.apache.flink.util.Collector;

/**
 * @author：suaxi
 * @date：2026/12/18 21:49
 */
public class OperatorBroadcastStateDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);

        // 数据流
        DataStream<User> data = env.socketTextStream("192.168.123.160", 8088)
                .map(line -> {
                    String[] fields = line.split(",");
                    return new User(fields[0], fields[1], fields[2], Integer.valueOf(fields[3]));
                });

        // 配置流（用于广播对应业务场景下所需的配置）
        DataStream<String> broadcastConfig = env.socketTextStream("192.168.123.160", 8089);

        // 1. 广播配置流
        MapStateDescriptor<String, Integer> broadcastStateDescriptor = new MapStateDescriptor<>("broadcast-state", Types.STRING, Types.INT);
        BroadcastStream<String> broadcastStream = broadcastConfig.broadcast(broadcastStateDescriptor);

        // 2. 连接数据流和广播后的配置流
        BroadcastConnectedStream<User, String> broadcastConnectedStream = data.connect(broadcastStream);

        broadcastConnectedStream
                .process(new BroadcastProcessFunction<User, String, String>() {

                    /**
                     * 处理数据流
                     * @param value The stream element.
                     * @param ctx A {@link ReadOnlyContext} that allows querying the timestamp of the element,
                     *     querying the current processing/event time and updating the broadcast state. The context
                     *     is only valid during the invocation of this method, do not store it.
                     * @param out The collector to emit resulting elements to
                     * @throws Exception
                     */
                    @Override
                    public void processElement(User value, BroadcastProcessFunction<User, String, String>.ReadOnlyContext ctx, Collector<String> out) throws Exception {
                        // 4. 通过上下文获取只读的广播状态
                        ReadOnlyBroadcastState<String, Integer> broadcastState = ctx.getBroadcastState(broadcastStateDescriptor);
                        Integer maxMoney = broadcastState.get("maxMoney");
                        if (maxMoney != null) {
                            if (value.getMoney() > maxMoney) {
                                out.collect(String.format("%s --- >%s的%s同学携带的班费较多，请班主任注意！", value, value.getClassNo(), value.getUsername()));
                            }
                        }
                    }

                    /**
                     * 处理广播流，可以修改广播状态
                     * @param value The stream element.
                     * @param ctx A {@link Context} that allows querying the timestamp of the element, querying the
                     *     current processing/event time and updating the broadcast state. The context is only valid
                     *     during the invocation of this method, do not store it.
                     * @param out The collector to emit resulting elements to
                     * @throws Exception
                     */
                    @Override
                    public void processBroadcastElement(String value, BroadcastProcessFunction<User, String, String>.Context ctx, Collector<String> out) throws Exception {
                        // 3. 通过上下文获取广播状态，并根据业务场景进行处理
                        BroadcastState<String, Integer> broadcastState = ctx.getBroadcastState(broadcastStateDescriptor);
                        System.out.println("当前广播配置（班费预警值）=" + Integer.valueOf(value));
                        broadcastState.put("maxMoney", Integer.valueOf(value));
                    }
                })
                .print();
        env.execute();

        // 当前广播配置（班费预警值）=23
        // User{id='2', username='刘波', classNo='1002', money=35, timestamp=null} --- >1002的刘波同学携带的班费较多，请班主任注意！
        // User{id='3', username='小八', classNo='1001', money=39, timestamp=null} --- >1001的小八同学携带的班费较多，请班主任注意！
        // 当前广播配置（班费预警值）=50
        // User{id='4', username='乌萨奇', classNo='1002', money=66, timestamp=null} --- >1002的乌萨奇同学携带的班费较多，请班主任注意！
    }
}
