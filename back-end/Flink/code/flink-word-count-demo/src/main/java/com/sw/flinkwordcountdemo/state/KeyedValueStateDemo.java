package com.sw.flinkwordcountdemo.state;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.flink.api.common.state.ValueState;
import org.apache.flink.api.common.state.ValueStateDescriptor;
import org.apache.flink.api.common.typeinfo.Types;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.KeyedProcessFunction;
import org.apache.flink.util.Collector;

/**
 * @author：suaxi
 * @date：2026/12/15 23:06
 */
public class KeyedValueStateDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        DataStream<User> data = env.socketTextStream("192.168.123.160", 8088)
                .map(line -> {
                    String[] fields = line.split(",");
                    return new User(fields[0], fields[1], fields[2], Integer.valueOf(fields[3]));
                });

        data
                .keyBy(User::getClassNo)
                .process(new KeyedProcessFunction<String, User, String>() {

                    // 1. 定义状态
                    ValueState<Integer> state;

                    @Override
                    public void open(Configuration parameters) throws Exception {
                        super.open(parameters);

                        // 定义状态描述器
                        ValueStateDescriptor<Integer> stateDescriptor = new ValueStateDescriptor<>("value-state", Types.INT);

                        // 2. 初始化状态
                        state = this.getRuntimeContext().getState(stateDescriptor);
                    }

                    @Override
                    public void processElement(User value, KeyedProcessFunction<String, User, String>.Context ctx, Collector<String> out) throws Exception {
                        // 3. 获取状态
                        Integer val = state.value();
                        if (val == null) {
                            val = 0;
                        }

                        val = val + value.getMoney();
                        out.collect(String.format("%s交了%d元班费，%s班截至目前班费为%d元", value.getUsername(), value.getMoney(), ctx.getCurrentKey(), val));

                        // 4. 更新状态
                        state.update(val);
                    }
                })
                .print();
        env.execute();

        // 孙笑川交了20元班费，1001班截至目前班费为20元
        // 刘波交了6元班费，1001班截至目前班费为26元
        // 药水哥交了3元班费，1002班截至目前班费为3元
    }
}
