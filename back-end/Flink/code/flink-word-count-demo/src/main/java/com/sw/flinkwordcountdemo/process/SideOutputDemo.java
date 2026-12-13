package com.sw.flinkwordcountdemo.process;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.flink.api.common.typeinfo.Types;
import org.apache.flink.streaming.api.datastream.DataStream;
import org.apache.flink.streaming.api.datastream.SingleOutputStreamOperator;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.KeyedProcessFunction;
import org.apache.flink.util.Collector;
import org.apache.flink.util.OutputTag;

/**
 * @author：suaxi
 * @date：2026/12/13 21:38
 */
public class SideOutputDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        DataStream<User> data = env.socketTextStream("192.168.123.160", 8088)
                .map(line -> {
                    String[] fields = line.split(",");
                    return new User(fields[0], fields[1], fields[2], Integer.valueOf(fields[3]));
                });

        OutputTag<String> outputTag = new OutputTag<>("notice", Types.STRING);
        SingleOutputStreamOperator<User> process = data
                .keyBy(User::getClassNo)
                .process(new KeyedProcessFunction<String, User, User>() {
                    @Override
                    public void processElement(User value, KeyedProcessFunction<String, User, User>.Context ctx, Collector<User> out) throws Exception {
                        if (value.getMoney() == 0) {
                            ctx.output(outputTag, String.format("%s今天没带零花钱", value.getUsername()));
                            return;
                        }
                        out.collect(value);
                    }
                });

        process.print("主流");
        process.getSideOutput(outputTag).printToErr("notice");

        env.execute();

        // 主流> User{id='1', username='孙笑川', classNo='1001', money=100, timestamp=null}
        // notice> 药水哥今天没带零花钱
        // 主流> User{id='3', username='刘波', classNo='1002', money=30, timestamp=null}
        // notice> 冬泳怪今天没带零花钱
        // 主流> User{id='5', username='小八', classNo='1003', money=10, timestamp=null}
    }
}
