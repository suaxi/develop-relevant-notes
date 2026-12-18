package com.sw.flinkwordcountdemo.state;

import org.apache.flink.api.common.functions.MapFunction;
import org.apache.flink.api.common.state.ListState;
import org.apache.flink.api.common.state.ListStateDescriptor;
import org.apache.flink.api.common.typeinfo.Types;
import org.apache.flink.runtime.state.FunctionInitializationContext;
import org.apache.flink.runtime.state.FunctionSnapshotContext;
import org.apache.flink.streaming.api.checkpoint.CheckpointedFunction;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;

/**
 * 以计算输入数据的个数为例
 *
 * @author：suaxi
 * @date：2026/12/18 21:27
 */
public class OperatorListStateDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        env.socketTextStream("192.168.123.160", 8088)
                .map(new CustomizeMapFunction())
                .print();
        env.execute();
    }

    public static class CustomizeMapFunction implements MapFunction<String, Integer>, CheckpointedFunction {

        private Integer count = 0;

        private ListState<Integer> state;

        @Override
        public Integer map(String value) throws Exception {
            return ++count;
        }

        /**
         * 本地变量持久化，将本地变量拷贝到算子状态中（开启 CheckPoint 时才会调用）
         *
         * @param context the context for drawing a snapshot of the operator
         * @throws Exception
         */
        @Override
        public void snapshotState(FunctionSnapshotContext context) throws Exception {
            // 1. 清空算子状态
            state.clear();
            // 2. 拷贝本地变量
            state.add(count);
        }

        /**
         * 初始化本地变量，程序启动和恢复时，从状态中把数据添加到本地变量，每个子任务都会调用
         *
         * @param context the context for initializing the operator
         * @throws Exception
         */
        @Override
        public void initializeState(FunctionInitializationContext context) throws Exception {
            System.out.println("initializeState...");

            // 1. 初始化算子状态
            ListStateDescriptor<Integer> stateDescriptor = new ListStateDescriptor<>("list-state", Types.INT);
            state = context.getOperatorStateStore().getListState(stateDescriptor);

            // 2. 从算子状态中将数据拷贝到本地变量
            if (context.isRestored()) {
                for (Integer i : state.get()) {
                    count += i;
                }
            }
        }
    }
}
