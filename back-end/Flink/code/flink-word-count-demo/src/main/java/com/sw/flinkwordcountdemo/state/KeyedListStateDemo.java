package com.sw.flinkwordcountdemo.state;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.flink.api.common.state.ListState;
import org.apache.flink.api.common.state.ListStateDescriptor;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.KeyedProcessFunction;
import org.apache.flink.util.Collector;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * @author：suaxi
 * @date：2026/12/15 23:20
 */
public class KeyedListStateDemo {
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
                    ListState<User> state;

                    @Override
                    public void open(Configuration parameters) throws Exception {
                        super.open(parameters);

                        // 定义状态描述器
                        ListStateDescriptor<User> stateDescriptor = new ListStateDescriptor<>("list-state", User.class);

                        // 2. 初始化状态
                        state = this.getRuntimeContext().getListState(stateDescriptor);
                    }

                    @Override
                    public void processElement(User value, KeyedProcessFunction<String, User, String>.Context ctx, Collector<String> out) throws Exception {
                        // 3. 更新状态
                        state.add(value);

                        List<User> userList = new ArrayList<>();
                        Iterable<User> userIterable = state.get();
                        userIterable.forEach(userList::add);

                        out.collect(String.format("%s走进%s班教室，现在教室里的学生共有：%s %d人", value.getUsername(), ctx.getCurrentKey(), userList.stream().map(User::getUsername).collect(Collectors.joining("，")), userList.size()));
                    }
                })
                .print();
        env.execute();

        // 孙笑川走进1001班教室，现在教室里的学生共有：孙笑川 1人
        // 刘波走进1001班教室，现在教室里的学生共有：孙笑川，刘波 2人
        // 药水哥走进1002班教室，现在教室里的学生共有：药水哥 1人
    }
}
