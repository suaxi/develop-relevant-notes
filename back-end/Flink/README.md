## Flink

*参考b站尚硅谷陈教授 Flink 1.17.0*



### 一、部署模式

#### 1. 会话模式（Session Mode）

概念：启动集群，保持一个会话，在这个会话中通过客户端提交作业，在集群启动时，所有的资源就已确定并加载，所提交的作业会竞争集群中的资源，适用于**单个规模较小、执行时间短的大量作业**。



#### 2. 单作业模式（Pre - Job Mode）

概念：为每个提交的作业启动一个集群，作业完成后，集群就会关闭且释放对应的资源。该模式需要借助资源管理框架（YARN、K8s等）来启动集群，Flink 本身无法以该模式直接运行。



#### 3. 应用模式（Application Mode）

概念：为每一个提交的作业单独启动一个 JobManager（即创建一个集群，由 JobManager 直接执行应用程序），单作业模式下，由客户端解析应用，再提交给 JobManager，资源占用较大。



### 二、运行模式

#### 1. Standalone

独立运行模式不依赖外部资源管理平台，一般用于开发、测试环境。



##### （1）会话模式

提前启动集群（集群资源是固定的），并通过 Web 页面客户端提交作业



##### （2）单作业模式

Flink 的 Standalone 集群不支持单作业模式部署，需借助外部平台。



##### （3）应用模式

通过官方文件的 standalone-job.sh 脚本来创建一个 JobManager。

注：执行的作业/应用需放置于 lib 目录下



#### 2. YARN

客户端将 Flink 应用提交给 Yarn 的 ResourceManager，ResourceManager 会向 Yarn 的 NodeManager 申请容器，Flink 会在申请到的容器上部署 JobManager 和 TaskManager 实例，从而启动集群，同时 Flink 会根据运行在 JobManager 上的作业所需要的 Slot 数量动态分配 TaskManager 资源。



##### （1）环境准备

Yarn 模式需要 Hadoop 和 HDFS，配置 Hadoop 环境变量

```bash
nano /etc/profile

HADOOP_HOME=/home/workspace/hadoop-3.3.4
export PATH=$PATH:$HADOOP_HOME/bin:$HADOOP_HOME/sbin
export HADOOP_CONF_DIR=${HADOOP_HOME}/etc/hadoop
export HADOOP_CLASSPATH=`hadoop classpath`
```



##### （2）会话模式

执行 `bin/yarn-session.sh -nm [jobName]` 启动，该模式下 Yarn 会动态分配集群资源

脚本参数说明：

- -d：分离模式，即后台运行，与 docker run -d 类似
- -jm（--jobManagerMemory）：指定 JobManager 使用的内容，单位默认 MB
- -nm（--name）：指定 job name
- -qu（--queue）：指定 Yarn 队列名
- -tm（--taskManager）：指定 TaskManager 使用的内容



##### （3）单作业模式

执行 `bin/flink run -d -t yarn-per-job -c [fullyQualifiedClassName] xxx.jar` 启动，启动过程遇到类加载器报错是，可通过修改配置文件解决

```bash
nano conf/flink-conf.yaml

classloader.check-leaked-classloader: false
```



##### （4）应用模式

与单作业模式类似，执行 `bin/flink run-application -t yarn-application -c [fullyQualifiedClassName] xxx.jar` 启动



#### 3. K8s 集群部署

部署原理与 Yarn 类似，可参照官网 Operator 文档：https://nightlies.apache.org/flink/flink-kubernetes-operator-docs-stable/



### 三、运行时架构

#### 1. 系统架构

![3.1系统架构](static/3.运行时架构/3.1系统架构.png)



##### （1）JobManager 作业管理器

概念：Flink 集群中任务管理、调度的核心，控制应用执行的主进程，即：每个任务都应该被唯一的 JobManager 控制执行。

包含以下3个组件：

- JobMaster

  负责处理单独的作业（Job），它与具体的作业是一一对应的。当作业提交时，JobMaster 会先接收要执行的应用，将其转换为 StreamGraph 后，再转换为 JobGraph（ExecutionGraph 执行图），其包含了所有所有可以并发执行的任务，之后 JobMaster 向资源管理器（ResourceManager）申请执行任务所需的资源（Slot），并将执行图分发到执行具体任务的 TaskManager

- ResourceManager（资源管理器）

  主要负责资源分配和管理，资源指 TaskManager 的任务槽（Task Slots），Flink 集群中的资源调配单元，包含用于执行计算的一组 CPU 和内存资源，一个任务对应一个 Slot

- Dispatcher（分发器）

  提供 REST 接口和 Web UI 管理界面，用于提交应用，并且为每一个新提交的作业启动一个新的 JobMaster 组件，该组件随部署模式的不同而不同



##### （2）TaskManager 任务管理器

任务管理器是 Flink 的工作进程，负责计算数据流（执行具体的作业），每个任务管理器都包含一定数量的 Task Slot，Slot 是资源调度的最小单位，其数量决定了任务管理器能并行处理的任务数。不同 TaskManager 之间可以进行数据交换。



#### 2. 核心概念

##### 2.1 并行度（Parallelism）

（1）并行子任务和并行度

当需要处理的数据量很大时，我们可以把一个算子操作，“复制”到多个节点，数据来了之后可以在其中任一节点执行，这样一个算子任务就被拆分成了多个并行的子任务（SubTask），再将它们分发到不同的节点，就真正实现了并行计算。

在 Flink 执行过程中，一个算子（operator）可以包含一个或多个子任务，这些子任务在不同线程、不同物理机或不同容器中完全独立的执行。

![3.2.1并行子任务和并行度](static/3.运行时架构/3.2.1.1并行子任务和并行度.png)

算子的子任务个数成为**并行度（Parallelism）**，包含并行子任务的数据流称为**并行数据流**，它需要多个分区（Stream Partition）来分配并行任务，**一个算子的最大并行度成为一个流程序的并行度**



（2）设置并行度

- setParallelism() 方法：

  ```java
  // 通过执行环境设置
  env.setParallelism(2);
  
  // 设置当前算子的并行度
  stream
      .map(word -> Tuple2.of(word, 1L))
      .setParallelism(2);
  ```

  

- 在 web ui 或命令行提交应用时设置

  - 命令行

    ```bash
    # -p 指定算子并行度
    bin/flink run –p 2 –c [fullyQualifiedClassName] xxx.jar
    ```

  - web ui

    ![3.2.1.2设置并行度](static/3.运行时架构/3.2.1.2设置并行度.png)

  - conf 配置文件

    ```bash
    # flink-conf.yaml
    # 默认值为 1
    parallelism.default: 1
    ```



##### 2.2 算子链（Operator Chain）

![3.2.1并行子任务和并行度](static/3.运行时架构/3.2.1.1并行子任务和并行度.png)

（1）算子间的数据传输

- 一对一（One to One, forwarding）

  该模式下数据流维护分区以及元素的顺序，即 source ---> map，source 读取完数据后可以直接发送给 map 继续处理，它们之间不需要重分区，也不用调整执行顺序，map 算子的子任务看到的元素个数和顺序与 source 算子的子任务产生的完全一样，遵循“一对一”的关系

- 重分区（Redistricting）

  该模式下的数据流分区会发生改变，如图中 map 算子之后的 keyBy/window 等算子， keyBy/window 算子与 sink 算子之间的数据流向，每个算子的子任务会根据数据传输策略，将数据发送到不同的下游目标任务，在这个过程中会发生数据重分区



（2）合并算子链

在 Flink 中，并行度相同的一对一算子操作，可以直接连接在一起形成一个大的任务，称为算子链（Operator Chain），可以减少线程上下文切换和基于缓冲区的数据交换，减少延时，提升吞吐量

![3.2.2合并算子链](static/3.运行时架构/3.2.2合并算子链.png)

上图中 source 和 map满足算子链的要求，可以直接合并形成一个任务（并行度相同），合并之后为两个并行子任务，最终这个作业有5个任务，由5个线程并行执行

注：Flink 顶层会自动优化可合并的算子链，在业务场景需要禁用某些算子的合并操作时，可在具体的算子后通过 `.disableChaining()` 方法禁用



##### 2.3 任务槽（Task Slots）

（1）任务槽

Flink 中每一个 TaskManager 都是一个 JVM 进程，在对 TaskManager 上运行任务占用的资源做出明确的划分，就称为任务槽，表示 TaskManager 拥有的计算资源的一个固定大小子集，这些资源用于独立执行一个子任务



（2）设置任务槽的数量

```bash
nano flink-conf.yaml

# 默认值为1（每个 TaskManager 的任务槽数为 1）
taskManager.numberOfStackSlots: 1
```

注：slot 仅用于隔离内存，不涉及 cpu 资源的隔离



（3）任务对任务槽的共享

在同一个作业（Job）中，不同任务节点（算子）的并行子任务，才可以放到同一个 slot 上执行，注：同一个算子的子任务必须分到不同的 slot 上，如：将资源密集型和非密集型的任务放到同一个 slot 中，它们会自行分配对资源的占用比例，从而让最重的活平均分配给所有的 TaskManager

slot 共享可以保持完整的作业管道，当某个 TaskManager 出故障时，其他节点可以不受影响，可以通过 `.slotSharingGroup([groupName])` 方法手动指定共享组，只有共享组名称相同的子任务，才会开启 slot 共享，反之不同组之间的任务互相隔离，必须分配到不同的 slot 上



##### 2.4 任务槽和并行度的关系

任务槽指 TaskManager 的并发执行能力，并行度指 TaskManager 运行程序时实际使用的并发能力

以3个 TaskManager，每个 TaskManager 有3个 slot （集群最多能并行执行9个同一算子的子任务），有3个子任务为例：

- 使用系统默认的并行度 1，不同算子的子任务共享槽，则占用1个 slot
- 并行度设置为2，则共有6个子任务，共享任务槽后占用2个 slot
- 并行度设置为9，则共有27个子任务，共享任务槽后占用9个 slot

注：standalone 单机模式下，只有当 slot 数量 >= 算子最大并行度（job 并行度）时，job 才会执行



##### 2.5 作业提交流程

（1）Standalone 会话模式作业提交流程

![3.2.5.1Standalone会话模式提交作业流程](static/3.运行时架构/3.2.5.1Standalone会话模式提交作业流程.png)



（2）逻辑流图/作业图/执行图/物理图

- 逻辑流图（StreamGraph）

  根据用户通过 DataStream API 所写的代码生成的最初的 DAG 图，表示应用程序的拓扑结构（一般在客户端完成）

- 作业图（JobGraph）

  StreamGraph 经过优化后生成作业图（JobGraph），它是提交给 JobManager 的数据结构，确定了当前作业中所有任务的划分；主要优化为：将多个符合条件的节点链接在一起合并成一个任务节点（即算子链），以减少数据交换的消耗（一般在客户端生成，在提交作业时传递给 JobMaster）

- 执行图（ExecutionGraph）

  JobMaster 收到 JobGraph 后，会根据它来生成执行图（ExecutionGraph），其是 JobGraph 的并行优化版本，作为调度层最核心的数据结构，它会按照并行度对并行子任务进行拆分，并明确任务间数据传输的方式（Redistribute、Forward等）

- 物理图（PhysicalGraph）

  JobMaster 生成执行图后，会将它分发给 TaskManager，各 TaskManager 根据执行图部署任务，最终的物理执行过程也会形成一张“图”，即物理图（PhysicalGraph），它在执行图的基础上进一步确定数据存放的位置和收发的具体方式

  ![3.2.5.2.1作业提交流程图](static/3.运行时架构/3.2.5.2.1作业提交流程图.png)

  ![3.2.5.2.2作业提交流程图](static/3.运行时架构/3.2.5.2.2作业提交流程图.png)



（3）Yarn应用模式作业提交流程

![3.2.5.3Yarn应用模式作业提交流程](static/3.运行时架构/3.2.5.3Yarn应用模式作业提交流程.png)



### 四、DataStream API

![4.1DataStream API](static/4.DataStream API/4.1DataStream API.png)



#### 1. 执行环境（Execution Environment）

Flink 程序可以在各种上下文环境中运行，在提交作业执行计算时，须先获取当前 Flink 的运行环境，从而建立起与 Flink 框架的联系，构建不同环境对应的运行过程



##### 1.1 创建执行环境

（1）getExecutionEnvironment

```java
// 如：程序独立运行，则返回本地执行环境
StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
```



（2）createLocalEnvironment

```java
// 该方式可以显示传入并行度参数，默认值为当前host的cpu核心对应的线程数
StreamExecutionEnvironment localEnv = StreamExecutionEnvironment.createLocalEnvironment();
```



（3）createRemoteEnvironment

```java
StreamExecutionEnvironment remoteEnv = StreamExecutionEnvironment
  		.createRemoteEnvironment(
    		"host",                   // JobManager主机名
    		8088,                     // JobManager进程端口号
   			"xxx/xxx/jarFile.jar"     // 提交给 JobManager 的 jar 包
		);
```



##### 1.2 执行模式（Execution Mode）

Flink 官方从 1.12 版本开始，推荐使用 DataStream API，在提交任务时将执行模式设置为 BATCH 进行批处理

DataStream API 执行模式：

- 流执行模式（Streaming）
- 批执行模式（Batch）
- 自动模式（AutoMatic）：该模式根据数据数据源是否有界自动选择执行模式



设置方式：

- 命令行

  ```bash
  bin/flink run -Dexecution.runtime-mode=BATCH ...
  ```

  

- 代码

  ```java
  // 实际业务场景中不推荐在代码里设置
  StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
  env.setRuntimeMode(RuntimeExecutionMode.BATCH);
  ```

  

##### 1.3 触发执行程序

Flink 是由事件驱动的，只有当数据真正输入时，才会触发计算，即延迟执行或懒执行

在算子后须显示调用 `execute()` 方法，该方法会一直同步等待作业完成，返回 JobExecutionResult 执行结果

```java
env.execute();
```



#### 2. 源算子（Source）

Flink 执行过程中，数据来源称为数据源（data source），读取数据的算子称为源算子（source operator），1.12之前的版本添加 source 的方式为：

```java
DataStream<String> stream = env.addSource(xxx);
```

入参称为源函数，需实现 SourceFunction 接口，1.12开始使用流批统一的 source 架构：

```java
DataStreamSource<String> stream = env.fromSource(xxx);
```



##### 2.1 准备环境

```java
package com.sw.flinkwordcountdemo.pojo;

import java.io.Serializable;
import java.util.Objects;

/**
 * @author：suaxi
 * @date：2026/11/7 21:05
 */
public class User implements Serializable {

    public String id;
    public String username;
    public String classNo;

    public User() {
    }

    public User(String id, String username, String classNo) {
        this.id = id;
        this.username = username;
        this.classNo = classNo;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getClassNo() {
        return classNo;
    }

    public void setClassNo(String classNo) {
        this.classNo = classNo;
    }

    @Override
    public String toString() {
        return "User{" +
                "id='" + id + '\'' +
                ", username='" + username + '\'' +
                ", classNo='" + classNo + '\'' +
                '}';
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        User user = (User) o;
        return Objects.equals(id, user.id) && Objects.equals(username, user.username) && Objects.equals(classNo, user.classNo);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, username, classNo);
    }
}

```

Flink 会把这样的类作为一种特殊的 POJO 数据类型来对待，方便数据的解析和序列化



##### 2.2 从集合中读取数据

```java
package com.sw.flinkwordcountdemo.source;

import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;

import java.util.Arrays;
import java.util.List;

/**
 * @author：suaxi
 * @date：2026/11/7 21:50
 */
public class FromCollection {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        List<Integer> data = List.of(1, 2, 3, 4, 5);
        DataStreamSource<Integer> ds = env.fromCollection(data);
        ds.print();
        env.execute();

        // 8> 3
        // 9> 4
        // 6> 1
        // 7> 2
        // 10> 5

    }
}

```



##### 2.3 从文件读取数据

pom 依赖

```xml
<dependency>
    <groupId>org.apache.flink</groupId>
    <artifactId>flink-connector-files</artifactId>
    <version>${flink.version}</version>
</dependency>
```

```java
package com.sw.flinkwordcountdemo.source;

import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.connector.file.src.FileSource;
import org.apache.flink.connector.file.src.reader.TextLineInputFormat;
import org.apache.flink.core.fs.Path;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;

/**
 * @author：suaxi
 * @date：2026/11/7 21:56
 */
public class FromFile {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        FileSource<String> data = FileSource.forRecordStreamFormat(new TextLineInputFormat(), new Path("input/wordCount.txt")).build();
        env.fromSource(data, WatermarkStrategy.noWatermarks(), "file").print();
        env.execute();

        // 5> sun xiao chuan
        // 5> yao shui ge
        // 5> liu bo
        // 5> Giao ge
    }
}

```



##### 2.4 从 Socket 读取数据

```java
DataStream<String> stream = env.socketTextStream("localhost", 8088);
```

该方式吞吐量较小，稳定性较差，一般常用于测试场景



##### 2.5 消息队列读取数据

以 RabbitMQ 为例

pom 依赖

```xml
<dependency>
    <groupId>org.apache.flink</groupId>
    <artifactId>flink-connector-rabbitmq</artifactId>
    <version>${flink.version}</version>
</dependency>
```

```java
package com.sw.flinkwordcountdemo.source;

import org.apache.flink.api.common.serialization.SimpleStringSchema;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.connectors.rabbitmq.RMQSource;
import org.apache.flink.streaming.connectors.rabbitmq.common.RMQConnectionConfig;

/**
 * @author：suaxi
 * @date：2026/11/7 22:03
 */
public class FromRabbitMQ {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        RMQConnectionConfig rmqConnectionConfig = new RMQConnectionConfig.Builder()
                .setHost("localhost")
                .setPort(5672)
                .build();
        DataStreamSource<?> ds = env.addSource(
                new RMQSource<>(
                        rmqConnectionConfig,
                        "FROM-QMQP-DEMO",
                        true,
                        new SimpleStringSchema()
                )).setParallelism(1);
        ds.print();
        env.execute();
    }
}

```



##### 2.6 从数据生成器读取数据

主要用于流任务、性能测试等场景

pom 依赖

```xml
<dependency>
    <groupId>org.apache.flink</groupId>
    <artifactId>flink-connector-datagen</artifactId>
    <version>${flink.version}</version>
</dependency>
```

```java
package com.sw.flinkwordcountdemo.source;

import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.api.common.typeinfo.Types;
import org.apache.flink.api.connector.source.util.ratelimit.RateLimiterStrategy;
import org.apache.flink.connector.datagen.source.DataGeneratorSource;
import org.apache.flink.connector.datagen.source.GeneratorFunction;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;

/**
 * @author：suaxi
 * @date：2026/11/7 22:54
 */
public class FromDataGenerator {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        DataGeneratorSource<String> data = new DataGeneratorSource<>(
                (GeneratorFunction<Long, String>) value -> "index-" + value,
                Long.MAX_VALUE,
                RateLimiterStrategy.perSecond(2),
                Types.STRING
        );
        env.fromSource(data, WatermarkStrategy.noWatermarks(), "data-generator").print();
        env.execute();
    }
}

```



##### 2.7 Flink 数据类型

Flink 使用“类型信息“（TypeInformation）来统一表示数据类型，TypeInformation 是 Flink 中所有类型描述符的基类

（1）支持的数据类型：

- **基本类型：**所有 Java 基本类型和包装类，还有 Void、String、Date、BigDecimal、BigInteger
- **数组：**基本类型数组、对象数组
- **复合数据**
- **TUPLE 元组：**Flink 内置的元组类型，从 Tuple0 - Tuple25，最多25个，不支持空字段
- **Scala 样例类及 Scala 元组：**不支持空字段
- **行类型（ROW）：**具有任意个字段的元组，可以为空
- **POJO：**Flink 自定义的类似于 Java Bean 的类
- **辅助类型：**Option、Either、List、Map
- **GENERIC 泛型：**
  - 如果未遵循 Flink POJO 类型的规范，会被当作泛型处理（存在类型擦除问题），且由 Kryo 序列化
  - POJO 规范：
    - 公共类
    - 有无参构造
    - 所有属性声明为 public
    - 所有属性的类型都是可以序列化的



（2）Type Hints 类型提示

Flink 拥有类型提取系统，可以分析函数的输入、返回类型，自动获取类型信息，从而获取对应的序列化/反序列化器，当遇到 Java 类型擦除时，Flink 提供了以下方法显示声明返回类型：

```java
.map(word -> Tuple2.of(word, 1L))
.returns(Types.TUPLE(Types.STRING, Types.LONG));
```

```java
.map(word -> Tuple2.of(word, 1L))
.returns(new TypeHint<Tuple2<Integer, SomeType>>(){})
```



#### 3. 转换算子（Transformation）

##### 3.1 基本转换算子（map/filter/flatMap）

（1）map 映射

主要用于将数据流中的数据进行转换，形成新的数据流

```java
package com.sw.flinkwordcountdemo.transform;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.flink.api.common.functions.MapFunction;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;

/**
 * @author：suaxi
 * @date：2026/11/8 22:33
 */
public class MapTransformation {
    public static void main(String[] args) throws Exception {
        // 以提取 User 中的 username 为例
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        DataStreamSource<User> data = env.fromElements(
                new User("1001", "孙笑川", "001"),
                new User("1002", "刘波", "001"),
                new User("2001", "药水哥", "003"),
                new User("3001", "乌萨奇", "004"),
                new User("3002", "小八", "004")
        );

        // 方式一：匿名内部类（实现MapFunction）
        // data.map(User::getUsername).print();

        // 方式二：传入 MapFunction 的实现类
        data.map(new UserMapImpl()).print();

        // 7> 孙笑川
        // 10> 乌萨奇
        // 11> 小八
        // 8> 刘波
        // 9> 药水哥
        env.execute();
    }

    public static class UserMapImpl implements MapFunction<User, String> {

        @Override
        public String map(User value) throws Exception {
            return value.getUsername();
        }
    }
}

```



（2）filter 过滤

对数据流执行过滤操作，返回包含符合条件元素的数据流

```java
package com.sw.flinkwordcountdemo.transform;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.flink.api.common.functions.FilterFunction;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;

/**
 * @author：suaxi
 * @date：2026/11/8 22:43
 */
public class FilterTransformation {
    public static void main(String[] args) throws Exception {
        // 过滤 classNo 等于 004 的数据
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        DataStreamSource<User> data = env.fromElements(
                new User("1001", "孙笑川", "001"),
                new User("1002", "刘波", "001"),
                new User("2001", "药水哥", "003"),
                new User("3001", "乌萨奇", "004"),
                new User("3002", "小八", "004")
        );

        // 方式一：匿名内部类
        // data.filter(item -> "004".equals(item.getClassNo())).print();

        // 方式二：传入 FilterFunction 的实现类
        data.filter(new UserFilterImpl()).print();
        env.execute();

        // 2> User{id='3002', username='小八', classNo='004'}
        // 1> User{id='3001', username='乌萨奇', classNo='004'}
    }

    public static class UserFilterImpl implements FilterFunction<User> {

        @Override
        public boolean filter(User value) throws Exception {
            return "004".equals(value.getClassNo());
        }
    }
}

```



（3）flatMap 扁平映射

主要用于将数据流打散拆分，再对拆分后的元素做转换处理，消费一个元素，可以产生零个或多个元素

```java
package com.sw.flinkwordcountdemo.transform;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.flink.api.common.functions.FlatMapFunction;
import org.apache.flink.api.common.typeinfo.Types;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.util.Collector;

/**
 * @author：suaxi
 * @date：2026/11/8 22:49
 */
public class FlatMapTransformation {
    public static void main(String[] args) throws Exception {
        // classNo 等于 001 时输出 username，classNo 等于 004 时输出 id 和 username
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        DataStreamSource<User> data = env.fromElements(
                new User("1001", "孙笑川", "001"),
                new User("1002", "刘波", "001"),
                new User("2001", "药水哥", "003"),
                new User("3001", "乌萨奇", "004"),
                new User("3002", "小八", "004")
        );

        // 方式一：匿名内部类
        // data.flatMap((User value, Collector<String> out) -> {
        //     if ("001".equals(value.getClassNo())) {
        //         out.collect(value.getUsername());
        //     }
        //
        //     if ("004".equals(value.getClassNo())) {
        //         out.collect(value.getId());
        //         out.collect(value.getUsername());
        //     }
        // }).returns(Types.STRING).print();

        // 方式二：传入 FilterFunction 的实现类
        data.flatMap(new FlatMapImpl()).print();
        env.execute();

        // 孙笑川
        // 刘波
        // 3001
        // 乌萨奇
        // 3002
        // 小八
    }

    public static class FlatMapImpl implements FlatMapFunction<User, String> {

        @Override
        public void flatMap(User value, Collector<String> out) throws Exception {
            if ("001".equals(value.getClassNo())) {
                out.collect(value.getUsername());
            }

            if ("004".equals(value.getClassNo())) {
                out.collect(value.getId());
                out.collect(value.getUsername());
            }
        }
    }
}

```



##### 3.2 聚合算子（Aggregation）

计算结果根据当前数据和之前的数据聚在一起进行汇总合并



（1）keyBy 按键区分

在 Flink DataStream 中没有直接提供聚合的 API，在对数据做聚合处理时，可以使用 `keyBy()` 分区来完成，即通过指定键（key），将数据从逻辑上划分为不同的分区（partitions），也就是将具有相同 key 的数据发送到对应的算子进行处理

Flink 内部实现通过计算 key 的 hash code 和模运算进行分区操作，所以如果 key 的类型为 Flink POJO 时，必须重写 hasCode() 方法

```java
package com.sw.flinkwordcountdemo.aggregation;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.flink.api.java.functions.KeySelector;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.datastream.KeyedStream;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;

/**
 * @author：suaxi
 * @date：2026/11/8 23:14
 */
public class KeyByAggregation {
    public static void main(String[] args) {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        DataStreamSource<User> data = env.fromElements(
                new User("1001", "孙笑川", "001"),
                new User("1002", "刘波", "001"),
                new User("2001", "药水哥", "003"),
                new User("3001", "乌萨奇", "004"),
                new User("3002", "小八", "004")
        );

        // 方式一：使用 lambda
        // KeyedStream<User, String> keyedStream = data.keyBy(User::getId);

        // 方式二： 匿名内部类实现 KeySelector
        KeyedStream<User, String> keyedStream = data.keyBy(new KeySelector<User, String>() {
            @Override
            public String getKey(User value) throws Exception {
                return value.id;
            }
        });
    }
}

```

需注意：

- keyBy 会将 DataStream 转为 KeyedStream（分区流、键控流），泛型中需指定当前元素类型和 key 的类型
- 先进行 keyBy 分区，才能进行后续的 sum、reduce 等聚合操作



（2）sum/min/max/minBy/maxBy 简单聚合

Flink 进行简单聚合的 API 主要有：

- sum()：对输入数据流的指定字段求和
- min()：对输入数据流的指定字段取最小值
- max()：对输入数据流的指定字段取最大值
- minBy()：同理 min() 操作，但 minBy() 会返回包含指定字段最小值的整条数据，而 min() 除指定字段外，其他字段返回的是输入流的第一条数据的
- maxBy()：同理 minBy()

```java
package com.sw.flinkwordcountdemo.aggregation;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.datastream.SingleOutputStreamOperator;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;

/**
 * @author：suaxi
 * @date：2026/11/8 23:24
 */
public class SimpleAggregation {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        DataStreamSource<User> data = env.fromElements(
                new User("1001", "孙笑川", "001"),
                new User("1002", "刘波", "001"),
                new User("2001", "药水哥", "003"),
                new User("3001", "乌萨奇", "004"),
                new User("3002", "小八", "004")
        );

        /**
         * 参数说明：
         * positionToMax 元素类型为 Tuple 时可以使用位置指定聚合字段
         * field 当数据流元素类型为 POJO 时，只能使用 file 指定聚合字段
         */
        SingleOutputStreamOperator<User> streamOperator = data.keyBy(User::getClassNo).max("id");
        streamOperator.print();
        env.execute();

        // User{id='1001', username='孙笑川', classNo='001'}
        // User{id='1002', username='孙笑川', classNo='001'}
        // User{id='2001', username='药水哥', classNo='003'}
        // User{id='3001', username='乌萨奇', classNo='004'}
        // User{id='3002', username='乌萨奇', classNo='004'}
    }
}

```

补充：

- 简单聚合算子的返回值是 `SingleOutputStreamOperator<T>` ，也就是将 KeyedStream 又转回了 DataStream（keyBy和聚合成对出现，聚合后的数据流元素类型不变）
- 聚合算子会为每一个 key 保存一个聚合的值，称为“状态”（state），当有新的数据输入时，算子会更新已保存的聚合值，并发送带有已更新聚合值的事件到下游算子，对于无界流来收，状态会一直保存，所以使用聚合算子时应尽量应用在包含有限个 key 的数据流上



（3）reduce 归约聚合

```java
package com.sw.flinkwordcountdemo.aggregation;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;

/**
 * @author：suaxi
 * @date：2026/11/8 23:39
 */
public class ReduceAggregation {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        DataStreamSource<User> data = env.fromElements(
                new User("1001", "孙笑川", "001", 10),
                new User("1002", "刘波", "001", 15),
                new User("2001", "药水哥", "003", 20),
                new User("3001", "乌萨奇", "004", 5),
                new User("3002", "小八", "004", 3)
        );

        data
                .keyBy(User::getClassNo)
                .reduce(((value1, value2) -> {
                    int money = value1.getMoney() + value1.getMoney();
                    System.out.println(value1.getClassNo() + "班的学生共有" + money + "块零花钱");
                    return value1;
                })).print();
        env.execute();

        // User{id='1001', username='孙笑川', classNo='001', money=10}
        // 001班的学生共有20块零花钱
        // User{id='1001', username='孙笑川', classNo='001', money=10}
        // User{id='2001', username='药水哥', classNo='003', money=20}
        // User{id='3001', username='乌萨奇', classNo='004', money=5}
        // 004班的学生共有10块零花钱
        // User{id='3001', username='乌萨奇', classNo='004', money=5}
    }
}

```

补充：

- reduce 参数支持 lambda 或实现了ReduceFunction接口的实现类等形式
- 同理简单聚合，reduce底层实现也保存了中间状态，在新数据流输入时做对应的更新并返回



##### 3.3 用户自定义函数（UFD）

用户自定义函数（user-defined function，UFD），即用户根据业务场景自定义处理逻辑的算子



（1）基础函数类（以 `FilterFunction<T>` 为例）：

- 实现 Flink 提供的函数式接口

  ```java
  package com.sw.flinkwordcountdemo.transform;
  
  import com.sw.flinkwordcountdemo.pojo.User;
  import org.apache.flink.api.common.functions.FilterFunction;
  import org.apache.flink.streaming.api.datastream.DataStreamSource;
  import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
  
  /**
   * @author：suaxi
   * @date：2026/11/8 22:43
   */
  public class FilterTransformation {
      public static void main(String[] args) throws Exception {
          // 过滤 classNo 等于 004 的数据
          StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
          DataStreamSource<User> data = env.fromElements(
                  new User("1001", "孙笑川", "001"),
                  new User("1002", "刘波", "001"),
                  new User("2001", "药水哥", "003"),
                  new User("3001", "乌萨奇", "004"),
                  new User("3002", "小八", "004")
          );
          
          data.filter(new UserFilterImpl()).print();
          env.execute();
      }
  
      public static class UserFilterImpl implements FilterFunction<User> {
  
          @Override
          public boolean filter(User value) throws Exception {
              return "004".equals(value.getClassNo());
          }
      }
  }
  
  ```

- 通过匿名内部类

  ```java
  package com.sw.flinkwordcountdemo.transform;
  
  import com.sw.flinkwordcountdemo.pojo.User;
  import org.apache.flink.api.common.functions.FilterFunction;
  import org.apache.flink.streaming.api.datastream.DataStreamSource;
  import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
  
  /**
   * @author：suaxi
   * @date：2026/11/8 22:43
   */
  public class FilterTransformation {
      public static void main(String[] args) throws Exception {
          // 过滤 classNo 等于 004 的数据
          StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
          DataStreamSource<User> data = env.fromElements(
                  new User("1001", "孙笑川", "001"),
                  new User("1002", "刘波", "001"),
                  new User("2001", "药水哥", "003"),
                  new User("3001", "乌萨奇", "004"),
                  new User("3002", "小八", "004")
          );
  
          data.filter(new FilterFunction<User>() {
              @Override
              public boolean filter(User value) throws Exception {
                  return "004".equals(value.getClassNo());
              }
          }).print();
          env.execute();
      }
  
      public static class UserFilterImpl implements FilterFunction<User> {
  
          @Override
          public boolean filter(User value) throws Exception {
              return "004".equals(value.getClassNo());
          }
      }
  }
  
  ```

- lambda

  ```java
  package com.sw.flinkwordcountdemo.transform;
  
  import com.sw.flinkwordcountdemo.pojo.User;
  import org.apache.flink.api.common.functions.FilterFunction;
  import org.apache.flink.streaming.api.datastream.DataStreamSource;
  import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
  
  /**
   * @author：suaxi
   * @date：2026/11/8 22:43
   */
  public class FilterTransformation {
      public static void main(String[] args) throws Exception {
          // 过滤 classNo 等于 004 的数据
          StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
          DataStreamSource<User> data = env.fromElements(
                  new User("1001", "孙笑川", "001"),
                  new User("1002", "刘波", "001"),
                  new User("2001", "药水哥", "003"),
                  new User("3001", "乌萨奇", "004"),
                  new User("3002", "小八", "004")
          );
  
          data.filter(item -> "004".equals(item.getClassNo())).print();
          env.execute();
      }
  }
  
  ```



（2）富函数类（Rich Function Classes）

Flink 提供的基础函数类都有对应的 Rich 版本，富函数额外提供获取运行环境上下文、生命周期钩子函数等功能

典型的声明周期函数有：

- open()：是 Rich Function 的初始化方法，在基础算子之前被调用
- close()：在生命周期末尾调用

```java
package com.sw.flinkwordcountdemo.transform;

import org.apache.flink.api.common.functions.RichMapFunction;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;

/**
 * @author：suaxi
 * @date：2026/11/9 22:59
 */
public class RichFunctionDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env
                .setParallelism(1)
                .fromElements(1, 2, 3, 4, 5)
                .map(new RichMapFunction<Integer, String>() {
                    @Override
                    public void open(Configuration parameters) throws Exception {
                        super.open(parameters);
                        System.out.println("作业[" + getRuntimeContext().getJobId() + "]初始化，调用open()方法");
                    }

                    @Override
                    public void close() throws Exception {
                        super.close();

                        System.out.println("作业[" + getRuntimeContext().getJobId() + "]执行完成，调用close()方法");
                    }

                    @Override
                    public String map(Integer value) throws Exception {
                        return "处理输入数据：" + value;
                    }
                })
                .print();
        env.execute();

        // 作业[8aeb80df701cada21206486ca97584c7]初始化，调用open()方法
        // 处理输入数据：1
        // 处理输入数据：2
        // 处理输入数据：3
        // 处理输入数据：4
        // 处理输入数据：5
        // 作业[8aeb80df701cada21206486ca97584c7]执行完成，调用close()方法
    }
}

```



##### 3.4 物理分区算子（Physical Partitioning）

常见的物理分区策略：随机分配（Random）、轮询（Round-Robin）、重缩放（Rescale）、广播（Broadcast）

```java
package com.sw.flinkwordcountdemo.partitioning;

import org.apache.flink.api.common.functions.Partitioner;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;

/**
 * @author：suaxi
 * @date：2026/11/9 23:08
 */
public class ShufflePartition {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(2);
        DataStreamSource<Integer> data = env.fromElements(1, 2, 3, 4, 5);

        // 随机分区：将流中的数据随机打乱，再传递到下游任务分区
        // data.shuffle().print();

        // 2> 1
        // 1> 3
        // 2> 2
        // 1> 5
        // 2> 4

        // 轮询：按顺序依次分发数据
        // data.rebalance().print();

        // 2> 1
        // 1> 2
        // 2> 3
        // 1> 4
        // 2> 5

        // 重缩放：与轮询类似，但 rescale 方法只给与自己对应的下游算子依次分发数据
        // data.rescale().print();

        // 1> 1
        // 2> 2
        // 1> 3
        // 2> 4
        // 1> 5

        // 广播：将流中的数据复制并发送给下游算子的所有并行任务中（每个分区都会收到相同的数据）
        // data.broadcast().print();

        // 1> 1
        // 2> 1
        // 1> 2
        // 2> 2
        // 1> 3
        // 2> 3
        // 1> 4
        // 2> 4
        // 1> 5
        // 2> 5

        // 全局分区：将流中的所有数据都发送到下游算子的第一个并行子任务中
        // data.global().print();

        // 1> 1
        // 1> 2
        // 1> 3
        // 1> 4
        // 1> 5

        // 自定义分区
        data.partitionCustom(new MyPartitioner(), key -> key).print();

        // 2> 1
        // 1> 2
        // 2> 3
        // 1> 4
        // 2> 5

        env.execute();
    }

    public static class MyPartitioner implements Partitioner<Integer> {

        @Override
        public int partition(Integer key, int numPartitions) {
            return key % numPartitions;
        }
    }
}

```

Flink 提供了 7 种分区方法（keyBy、one-to-one、shuffle、Round-Robin、rescale、broadcast、global）和 1 种自定义分区方法（partitioner）



##### 3.5 分流

```java
package com.sw.flinkwordcountdemo.split;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.flink.api.common.typeinfo.Types;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.datastream.SideOutputDataStream;
import org.apache.flink.streaming.api.datastream.SingleOutputStreamOperator;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.ProcessFunction;
import org.apache.flink.util.Collector;
import org.apache.flink.util.OutputTag;

/**
 * @author：suaxi
 * @date：2026/11/14 21:25
 */
public class SplitDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        DataStreamSource<User> data = env.fromElements(
                new User("1001", "孙笑川", "001"),
                new User("1002", "刘波", "001"),
                new User("2001", "药水哥", "003"),
                new User("3001", "乌萨奇", "004"),
                new User("3002", "小八", "004")
        );

        // 以侧输出流（侧流）为例
        OutputTag<User> split1 = new OutputTag<>("split-1", Types.POJO(User.class)) {
        };
        OutputTag<User> split2 = new OutputTag<>("split-2", Types.POJO(User.class)) {
        };
        OutputTag<User> split3 = new OutputTag<>("split-3", Types.POJO(User.class)) {
        };

        SingleOutputStreamOperator<User> process = data.process(new ProcessFunction<>() {
            @Override
            public void processElement(User value, ProcessFunction<User, User>.Context ctx, Collector<User> out) throws Exception {
                if ("001".equals(value.getClassNo())) {
                    ctx.output(split1, value);
                } else if ("003".equals(value.getClassNo())) {
                    ctx.output(split2, value);
                } else {
                    out.collect(value);
                }
            }
        });

        process.print("主流");
        SideOutputDataStream<User> sideOutput1 = process.getSideOutput(split1);
        SideOutputDataStream<User> sideOutput2 = process.getSideOutput(split2);
        SideOutputDataStream<User> sideOutput3 = process.getSideOutput(split3);
        sideOutput1.print("侧流1");
        sideOutput2.print("侧流2");
        sideOutput3.print("侧流3");
        env.execute();

        // 侧流1> User{id='1001', username='孙笑川', classNo='001', money=null}
        // 侧流1> User{id='1002', username='刘波', classNo='001', money=null}
        // 侧流2> User{id='2001', username='药水哥', classNo='003', money=null}
        // 主流> User{id='3001', username='乌萨奇', classNo='004', money=null}
        // 主流> User{id='3002', username='小八', classNo='004', money=null}
    }
}

```



##### 3.6 合流

（1）联合（Union）

联合操作要求不同流中的**数据类型必须相同**，合并后的新流包括所有流中的元素

```java
package com.sw.flinkwordcountdemo.combine;

import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;

/**
 * @author：suaxi
 * @date：2026/11/14 21:34
 */
public class UnionDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        DataStreamSource<String> data1 = env.fromElements("a", "b", "c");
        DataStreamSource<Integer> data2 = env.fromElements(1, 2, 3);
        data1.union(data2.map(String::valueOf)).print();
        env.execute();
    }
}

```



（2）连接（Connect）

Connect 可以连接2条不同类型元素的流，连接后依然可以调用 Flink API 提供的算子处理各自流中的元素

```java
package com.sw.flinkwordcountdemo.combine;

import org.apache.flink.streaming.api.datastream.ConnectedStreams;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.datastream.SingleOutputStreamOperator;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.co.CoMapFunction;

/**
 * @author：suaxi
 * @date：2026/11/14 21:43
 */
public class ConnectDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        DataStreamSource<String> data1 = env.fromElements("a", "b", "c");
        DataStreamSource<Integer> data2 = env.fromElements(1, 2, 3);

        ConnectedStreams<String, Integer> connect = data1.connect(data2);
        SingleOutputStreamOperator<Object> map = connect.map(new CoMapFunction<String, Integer, Object>() {
            @Override
            public Object map1(String value) throws Exception {
                // 只处理流1
                return "stream-1: " + value;
            }

            @Override
            public Object map2(Integer value) throws Exception {
                // 只处理流2
                return "stream-2: " + value;
            }
        });
        map.print();
        env.execute();

        // stream-1: a
        // stream-2: 1
        // stream-1: b
        // stream-2: 2
        // stream-1: c
        // stream-2: 3
    }
}

```



（3）CoProcessFunction

CoProcessFunction 可以将不同流中 key 相同的数据分区后进行各自处理（通过 `keyBy()` 方法实现分区）

```java
package com.sw.flinkwordcountdemo.combine;

import org.apache.flink.api.java.tuple.Tuple;
import org.apache.flink.api.java.tuple.Tuple2;
import org.apache.flink.api.java.tuple.Tuple3;
import org.apache.flink.streaming.api.datastream.ConnectedStreams;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.datastream.SingleOutputStreamOperator;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.co.CoProcessFunction;
import org.apache.flink.util.Collector;

import java.util.HashMap;
import java.util.Map;

/**
 * @author：suaxi
 * @date：2026/11/14 21:50
 */
public class CoProcessFunctionDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(2);
        DataStreamSource<Tuple2<Integer, String>> data1 = env.fromElements(
                Tuple2.of(1, "乌萨奇"),
                Tuple2.of(2, "孙笑川"),
                Tuple2.of(1, "小八"),
                Tuple2.of(2, "药水哥")
        );
        DataStreamSource<Tuple3<Integer, String, String>> data2 = env.fromElements(
                Tuple3.of(1, "乌萨奇", "吉伊卡哇"),
                Tuple3.of(2, "孙笑川", "6324"),
                Tuple3.of(1, "小八", "吉伊卡哇"),
                Tuple3.of(2, "药水哥", "金色维也纳")
        );

        ConnectedStreams<Tuple2<Integer, String>, Tuple3<Integer, String, String>> connect = data1.connect(data2);

        // keyBy 分区
        ConnectedStreams<Tuple2<Integer, String>, Tuple3<Integer, String, String>> connectKeyBy = connect.keyBy(o1 -> o1.f0, o2 -> o2.f0);
        SingleOutputStreamOperator<Object> process = connectKeyBy.process(new CoProcessFunction<Tuple2<Integer, String>, Tuple3<Integer, String, String>, Object>() {
            final Map<String, Tuple2<Integer, String>> streamElement1 = new HashMap<>();
            final Map<String, Tuple3<Integer, String, String>> streamElement2 = new HashMap<>();

            @Override
            public void processElement1(Tuple2<Integer, String> value, CoProcessFunction<Tuple2<Integer, String>, Tuple3<Integer, String, String>, Object>.Context ctx, Collector<Object> out) throws Exception {
                String key = value.f0 + value.f1;
                if (!streamElement1.containsKey(key)) {
                    streamElement1.put(key, value);
                }

                if (streamElement2.containsKey(key)) {
                    Tuple3<Integer, String, String> currentElement = streamElement2.get(key);
                    out.collect(String.format("\"%s\"来自%s", value.f1, currentElement.f2));
                }
            }

            @Override
            public void processElement2(Tuple3<Integer, String, String> value, CoProcessFunction<Tuple2<Integer, String>, Tuple3<Integer, String, String>, Object>.Context ctx, Collector<Object> out) throws Exception {
                String key = value.f0 + value.f1;
                if (!streamElement2.containsKey(key)) {
                    streamElement2.put(key, value);
                }

                if (streamElement1.containsKey(key)) {
                    out.collect(String.format("\"%s\"来自%s", value.f1, value.f2));
                }
            }
        });
        process.print();
        env.execute();

        // 2> "乌萨奇"来自吉伊卡哇
        // 2> "孙笑川"来自6324
        // 2> "小八"来自吉伊卡哇
        // 2> "药水哥"来自金色维也纳
    }
}

```



#### 4. 输出算子（Sink）

##### 4.1 输出到文件

Flink 提供了行编码（Row-encoded）和批处理编码（Bulk-encoded）API

```java
package com.sw.flinkwordcountdemo.sink;

import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.api.common.serialization.SimpleStringEncoder;
import org.apache.flink.api.common.typeinfo.Types;
import org.apache.flink.api.connector.source.util.ratelimit.RateLimiterStrategy;
import org.apache.flink.configuration.MemorySize;
import org.apache.flink.connector.datagen.source.DataGeneratorSource;
import org.apache.flink.connector.datagen.source.GeneratorFunction;
import org.apache.flink.connector.file.sink.FileSink;
import org.apache.flink.core.fs.Path;
import org.apache.flink.streaming.api.CheckpointingMode;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.sink.filesystem.OutputFileConfig;
import org.apache.flink.streaming.api.functions.sink.filesystem.bucketassigners.DateTimeBucketAssigner;
import org.apache.flink.streaming.api.functions.sink.filesystem.rollingpolicies.DefaultRollingPolicy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZoneId;

/**
 * @author：suaxi
 * @date：2026/11/16 21:49
 */
public class FileSinkDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(2);
        // 开启checkpoint
        env.enableCheckpointing(300, CheckpointingMode.EXACTLY_ONCE);

        DataGeneratorSource<String> data = new DataGeneratorSource<>(
                (GeneratorFunction<Long, String>) value -> "index-" + value,
                1000,
                RateLimiterStrategy.perSecond(1),
                Types.STRING
        );

        DataStreamSource<String> ds = env.fromSource(data, WatermarkStrategy.noWatermarks(), "data-generator");

        FileSink<String> fileSink = FileSink
                .<String>forRowFormat(new Path("D:/sandbox"), new SimpleStringEncoder<>(StandardCharsets.UTF_8.name()))
                .withOutputFileConfig(OutputFileConfig.builder()
                        .withPartSuffix(".log")
                        .build())
                // 按目录分桶
                .withBucketAssigner(new DateTimeBucketAssigner<>("yyyyMMddHH", ZoneId.systemDefault()))
                // 文件滚动策略
                .withRollingPolicy(DefaultRollingPolicy.builder()
                        .withInactivityInterval(Duration.ofHours(1))
                        .withMaxPartSize(new MemorySize(1024))
                        .build())
                .build();

        ds.sinkTo(fileSink);
        env.execute();
    }
}

```



##### 4.2 输出到消息队列

以 RabbitMQ 为例

```java
package com.sw.flinkwordcountdemo.sink;

import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.api.common.serialization.SimpleStringSchema;
import org.apache.flink.api.common.typeinfo.Types;
import org.apache.flink.api.connector.source.util.ratelimit.RateLimiterStrategy;
import org.apache.flink.connector.datagen.source.DataGeneratorSource;
import org.apache.flink.connector.datagen.source.GeneratorFunction;
import org.apache.flink.streaming.api.CheckpointingMode;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.connectors.rabbitmq.RMQSink;
import org.apache.flink.streaming.connectors.rabbitmq.common.RMQConnectionConfig;

/**
 * @author：suaxi
 * @date：2026/11/16 22:44
 */
public class SinkMQDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(2);
        // 开启checkpoint
        env.enableCheckpointing(300, CheckpointingMode.EXACTLY_ONCE);

        DataGeneratorSource<String> data = new DataGeneratorSource<>(
                (GeneratorFunction<Long, String>) value -> "index-" + value,
                10,
                RateLimiterStrategy.perSecond(1),
                Types.STRING
        );

        DataStreamSource<String> ds = env.fromSource(data, WatermarkStrategy.noWatermarks(), "data-generator");
        RMQConnectionConfig rmqConnectionConfig = new RMQConnectionConfig.Builder()
                .setHost("192.168.123.88")
                .setPort(5672)
                .setUserName("admin")
                .setPassword("123456")
                .setVirtualHost("/")
                .build();
        ds.addSink(new RMQSink<>(rmqConnectionConfig, "FINK_TO_MQ", new SimpleStringSchema()));
        env.execute();
    }
}

```



##### 4.3 输出到 MySQL

```xml
<!-- flink-connector-jdbc -->
<dependency>
    <groupId>org.apache.flink</groupId>
    <artifactId>flink-connector-jdbc</artifactId>
    <version>3.4.0-1.20</version>
</dependency>

<!-- mysql -->
<dependency>
    <groupId>mysql</groupId>
    <artifactId>mysql-connector-java</artifactId>
    <version>8.0.13</version>
</dependency>
```

```java
package com.sw.flinkwordcountdemo.sink;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.flink.connector.jdbc.JdbcConnectionOptions;
import org.apache.flink.connector.jdbc.JdbcExecutionOptions;
import org.apache.flink.connector.jdbc.JdbcSink;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.sink.SinkFunction;

/**
 * @author：suaxi
 * @date：2026/11/16 23:06
 */
public class SinkMySQLDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        DataStreamSource<User> data = env.fromElements(
                new User("1001", "孙笑川", "001"),
                new User("1002", "刘波", "001"),
                new User("2001", "药水哥", "003"),
                new User("3001", "乌萨奇", "004"),
                new User("3002", "小八", "004")
        );

        SinkFunction<User> jdbcSink = JdbcSink.<User>sink(
                // sql
                "insert into t_user (id, name, class_no) values (?, ?, ?)",
                (statement, user) -> {
                    statement.setString(1, user.getId());
                    statement.setString(2, user.getUsername());
                    statement.setString(3, user.getClassNo());
                },
                // 执行参数
                JdbcExecutionOptions.builder()
                        .withBatchSize(500)
                        .withBatchIntervalMs(200)
                        .withMaxRetries(3)
                        .build(),
                new JdbcConnectionOptions
                        .JdbcConnectionOptionsBuilder()
                        .withUrl("jdbc:mysql://192.168.123.88:3306/flink-demo?useSSL=false&serverTimezone=Asia/Shanghai&useUnicode=true&characterEncoding=utf8")
                        .withDriverName("com.mysql.cj.jdbc.Driver")
                        .withUsername("root")
                        .withPassword("123456")
                        .build()
        );

        data.addSink(jdbcSink);
        env.execute();
    }
}

```



##### 4.4 自定义 Sink

如果 Flink 官方提供的 Sink API 不满足当前业务场景和需求，可通过实现 SinkFunction 接口或继承 RichSinkFunction 抽象类自定义输出算子，再通过 `xxxStream.addSink(new CustomizeSink<String>())` 调用



### 五、时间和窗口

#### 1. 窗口

##### 1.1 概念

在 Flink 中，可以把窗口看作“桶”，窗口可以将流分割成有限大小的多个存储桶（bucket），每个数据都会分发到对应的桶中，当到达窗口结束时间时，就对每个桶中收集的数据进行处理

![1.1窗口](static/5.时间和窗口/1.1窗口.png)

注：当有落在这个窗口区间范围的数据到达时，Flink 才会动态创建窗口



##### 1.2 分类

（1）按照驱动类型

时间窗口（Time Window）：以时间点定义窗口的开始和结束，即截取某一时间段的数据，到达结束时间时，窗口不再收集数据，触发对应的计算，并关闭窗口

计数窗口（Count Window）：基于元素的个数来截取数据，达到指定个数时触发计算并关闭窗口



（2）按照数据分配规则

滚动窗口（Tumbling Window）：根据定义的**窗口大小**，对数据进行“均匀切片”，窗口之间没有重叠，也不存在间隔，每条数据都会被分配到一个窗口中，且只属于一个窗口

![1.2.2.1滚动窗口](static/5.时间和窗口/1.2.2.1滚动窗口.png)



滑动窗口（Sliding Window）：窗口大小也是固定的，但窗口与窗口之间不是首尾相接，通过窗口大小、滑动步长（计算频率）两个参数来定义，适用于计算频率较高的业务场景

![1.2.2.2滑动窗口](static/5.时间和窗口/1.2.2.2滑动窗口.png)

注：当滑动步长小于窗口大小时，窗口就会出现重叠，这时数据的分配根据窗口大小与步长的比值来决定



会话窗口（Session Window）：基于会话（session）对数据进行分组，通过会话超时时间参数决定两个窗口之间的间隔，且窗口之间没有任何关联

![1.2.2.3会话窗口](static/5.时间和窗口/1.2.2.3会话窗口.png)

如果相邻两个数据到来的时间间隔（gap）小于指定大小（size），代表会话还在保持，这两个数据属于同一窗口，当 gap 大于 size 时，数据属于下一个窗口，且前一个窗口应当关闭



全局窗口（Global Window）：会将具有相同 key 的数据分配到同一个窗口中，且窗口没有结束时间，通过触发器（Trigger）触发计算，默认不会触发

![1.2.2.4全局窗口](static/5.时间和窗口/1.2.2.4全局窗口.png)



##### 1.3 窗口 API

（1）Keyed 和 Non-Keyed

按键分区窗口（Keyed Window）：通过 keyBy() 方法将相同 key 的数据发送到同一个并行子任务，窗口操作会基于每个 key 进行单独的处理，即每个 key 都定义了一组窗口，并各自进行独立计算

```java
dataStream.keyBy(xxx)
          .window(xxx)
```



非按键分区窗口（Non-Keyed Window）：不进行数据分区，在一个子任务上进行计算，即并行度值为 1（该模式下手动设置并行度无效）

```java
// windowAll 方法是非并行操作
dataStream.windowAll(xxx)
```



（2）窗口 API

```java
dataStream.keyBy(xxx)
          .window([window assigner]) // 窗口分配器，指定窗口类型
          .aggregate([window function])  // 窗口函数，定义处理逻辑
```



（3）全局窗口

```java
// 全局窗口（一般用于自定义窗口的业务场景，需通过 trigger 触发器触发）
dataStream.keyBy(...)
       .window(GlobalWindows.create());
```



##### 1.4 窗口分配器

窗口分配器（Window Assigners）：定义数据该被“分配”到哪个窗口

（1）时间窗口

```java
// 滚动窗口
// .of() 方法可以指定窗口大小
dataStream.keyBy(...)
       .window(TumblingProcessingTimeWindows.of(Time.seconds(10)))
       .aggregate(...)
```

```java
// 滑动窗口
// .of() 方法指定窗口大小、滑动步长
dataStream.keyBy(...)
       .window(SlidingProcessingTimeWindows.of(Time.seconds(10)，Time.seconds(5)))
       .aggregate(...)
```

```java
// 会话窗口
// .withGap() 方法指定会话超时时间
dataStream.keyBy(...)
       .window(ProcessingTimeSessionWindows.withGap(Time.seconds(10)))
       .aggregate(...)
```

```java
// 滚动事件时间窗帘
dataStream.keyBy(...)
       .window(TumblingEventTimeWindows.of(Time.seconds(5)))
       .aggregate(...)
```

```java
// 滑动事件时间窗口
dataStream.keyBy(...)
       .window(SlidingEventTimeWindows.of(Time.seconds(10)，Time.seconds(5)))
       .aggregate(...)
```

```java
// 事件时间会话窗口
dataStream.keyBy(...)
       .window(EventTimeSessionWindows.withGap(Time.seconds(10)))
       .aggregate(...)
```



（2）计数窗口

计数窗口底层基于全局窗口（Global Window）实现

```java
// 滚动计数窗口
// 当窗口中的元素数量达到5时，就会触发计算并关闭窗口
dataStream.keyBy(...)
       .countWindow(5)
```

```java
// 滑动计数窗口
// 第一个参数表示窗口大小，第二个参数表示步长，即每个窗口统计10个数据，每隔3个就触发一次计算
dataStream.keyBy(...)
       .countWindow(10，3)

```



##### 1.5 窗口函数

窗口函数（Window Functions）：对窗口中收集的数据进行什么样的计算操作，根据处理方式分为：增量聚合函数、全局窗口函数

![1.5.1窗口函数](static/5.时间和窗口/1.5.1窗口函数.png)

（1）增量聚合函数

规约函数（ReduceFunction）

聚合状态的结果、输出类型必须和输入数据类型一致

```java
package com.sw.flinkwordcountdemo.window;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.flink.api.common.functions.ReduceFunction;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.windowing.assigners.TumblingProcessingTimeWindows;
import org.apache.flink.streaming.api.windowing.time.Time;

/**
 * @author：suaxi
 * @date：2026/11/20 23:59
 */
public class ReduceFunctionDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        DataStreamSource<User> data = env.fromElements(
                new User("1001", "孙笑川", "001", 100),
                new User("1002", "刘波", "001", 50),
                new User("2001", "药水哥", "003", 30),
                new User("3001", "乌萨奇", "004", 200),
                new User("3002", "小八", "004", 20)
        );

        data.keyBy(User::getClassNo)
                // 设置滚动事件事件窗口
                .window(TumblingProcessingTimeWindows.of(Time.seconds(2)))
                .reduce(new ReduceFunction<User>() {
                    @Override
                    public User reduce(User value1, User value2) throws Exception {
                        System.out.printf("共有零花钱%d元%n", value1.getMoney() + value1.getMoney());
                        return new User(null, null, value1.getClassNo(), value1.getMoney() + value2.getMoney());
                    }
                })
                .print();
        env.execute();

        // 共有零花钱200元
        // 共有零花钱400元
    }
}

```



聚合函数（AggregateFunction）

聚合函数不受规约函数类型必须一致的限制，包含输入类型（IN）、累加器类型（ACC）、输出类型（OUT），包含四个方法：

- createAccumulator()：创建累加器，每个聚合任务只调用一次
- add()：将输入元素添加到累加器中
- getResult()：从累加器中提取聚合后的结果
- merge()：合并两个累加器，并将合并后的状态作为一个累加器返回

```java
package com.sw.flinkwordcountdemo.window;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.api.common.functions.AggregateFunction;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.windowing.assigners.TumblingEventTimeWindows;
import org.apache.flink.streaming.api.windowing.time.Time;

/**
 * @author：suaxi
 * @date：2026/11/21 15:11
 */
public class AggregateWindowFunctionDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        DataStreamSource<User> data = env.fromElements(
                new User("1001", "孙笑川", "001", 100),
                new User("1002", "刘波", "001", 50),
                new User("2001", "药水哥", "003", 30),
                new User("3001", "乌萨奇", "004", 200),
                new User("3002", "小八", "004", 20)
        );
        data.assignTimestampsAndWatermarks(WatermarkStrategy.<User>forMonotonousTimestamps().withTimestampAssigner((user, timestamp) -> System.currentTimeMillis()))
                .keyBy(User::getClassNo)
                .window(TumblingEventTimeWindows.of(Time.seconds(2)))
                .aggregate(new AggregateFunction<User, Integer, String>() {
                    @Override
                    public Integer createAccumulator() {
                        System.out.println("创建累加器");
                        return 0;
                    }

                    @Override
                    public Integer add(User value, Integer accumulator) {
                        System.out.println("调用add()方法");
                        return accumulator + value.getMoney();
                    }

                    @Override
                    public String getResult(Integer accumulator) {
                        System.out.println("调用getResult()方法");
                        System.out.printf("共有零花钱%d元%n", accumulator);
                        return accumulator.toString();
                    }

                    @Override
                    public Integer merge(Integer a, Integer b) {
                        return null;
                    }
                })
                .print();
        env.execute();

        // 创建累加器
        // 调用add()方法
        // 调用add()方法
        // 创建累加器
        // 调用add()方法
        // 创建累加器
        // 调用add()方法
        // 调用add()方法
        // 调用getResult()方法
        // 共有零花钱150元
        // 150
        // 调用getResult()方法
        // 共有零花钱220元
        // 220
        // 调用getResult()方法
        // 共有零花钱30元
        // 30
    }
}

```



全窗口函数（Full Window Function）

```java
// 窗口函数 WindowFunction
dataStream
    .keyBy([key selector])
    .window([window assigner])
    .apply(new MyCustomizeWindowFunction());
```

```java
package com.sw.flinkwordcountdemo.window;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.commons.lang3.time.DateFormatUtils;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.windowing.ProcessWindowFunction;
import org.apache.flink.streaming.api.windowing.assigners.TumblingProcessingTimeWindows;
import org.apache.flink.streaming.api.windowing.time.Time;
import org.apache.flink.streaming.api.windowing.windows.TimeWindow;
import org.apache.flink.util.Collector;

/**
 * 处理窗口函数
 *
 * @author：suaxi
 * @date：2026/11/21 15:24
 */
public class ProcessWindowFunctionDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        DataStreamSource<User> data = env.fromElements(
                new User("1001", "孙笑川", "001", 100),
                new User("1002", "刘波", "001", 50),
                new User("2001", "药水哥", "003", 30),
                new User("3001", "乌萨奇", "004", 200),
                new User("3002", "小八", "004", 20)
        );
        data.keyBy(User::getClassNo)
                .window(TumblingProcessingTimeWindows.of(Time.milliseconds(50)))
                .process(new ProcessWindowFunction<User, String, String, TimeWindow>() {
                    @Override
                    public void process(String s, ProcessWindowFunction<User, String, String, TimeWindow>.Context context, Iterable<User> elements, Collector<String> out) throws Exception {
                        long count = elements.spliterator().estimateSize();
                        String start = DateFormatUtils.format(context.window().getStart(), "yyyy-MM-dd HH:mm:ss.SSS");
                        String end = DateFormatUtils.format(context.window().getEnd(), "yyyy-MM-dd HH:mm:ss.SSS");
                        out.collect(String.format("%s窗口[%s - %s]包含%d条数据", s, start, end, count));
                    }
                })
                .print();
        env.execute();

        // 001窗口[2026-11-21 15:35:39.700 - 2026-11-21 15:35:39.750]包含1条数据
        // 004窗口[2026-11-21 15:35:39.750 - 2026-11-21 15:35:39.800]包含2条数据
        // 003窗口[2026-11-21 15:35:39.750 - 2026-11-21 15:35:39.800]包含1条数据
        // 001窗口[2026-11-21 15:35:39.750 - 2026-11-21 15:35:39.800]包含1条数据
    }
}

```

```java
package com.sw.flinkwordcountdemo.window;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.commons.lang3.time.DateFormatUtils;
import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.api.common.functions.AggregateFunction;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.windowing.ProcessWindowFunction;
import org.apache.flink.streaming.api.windowing.assigners.TumblingEventTimeWindows;
import org.apache.flink.streaming.api.windowing.time.Time;
import org.apache.flink.streaming.api.windowing.windows.TimeWindow;
import org.apache.flink.util.Collector;

/**
 * 增量聚合函数、全窗口函数结合使用
 * 1. 增量聚合函数处理窗口数据（来一条处理一条）
 * 2. 全窗口函数触发计算时（增量聚合的结果传递给全窗口函数），处理逻辑输出结果
 *
 * @author：suaxi
 * @date：2026/11/21 15:39
 */
public class AggregateAndProcessWindowFunctionDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        DataStreamSource<User> data = env.fromElements(
                new User("1001", "孙笑川", "001", 100),
                new User("1002", "刘波", "001", 50),
                new User("2001", "药水哥", "003", 30),
                new User("3001", "乌萨奇", "004", 200),
                new User("3002", "小八", "004", 20)
        );
        data.assignTimestampsAndWatermarks(WatermarkStrategy.<User>forMonotonousTimestamps().withTimestampAssigner((user, timestamp) -> System.currentTimeMillis()))
                .keyBy(User::getClassNo)
                .window(TumblingEventTimeWindows.of(Time.seconds(2)))
                .aggregate(new MyAggregateFunction(), new MyProcessFunction())
                .print();
        env.execute();

        // 创建累加器
        // 调用add()方法
        // 调用add()方法
        // 创建累加器
        // 调用add()方法
        // 创建累加器
        // 调用add()方法
        // 调用add()方法
        // 调用getResult()方法
        // 共有零花钱150元
        // 001窗口[2026-11-21 15:50:04.000 - 2026-11-21 15:50:06.000]包含1条数据
        // 调用getResult()方法
        // 共有零花钱220元
        // 004窗口[2026-11-21 15:50:04.000 - 2026-11-21 15:50:06.000]包含1条数据
        // 调用getResult()方法
        // 共有零花钱30元
        // 003窗口[2026-11-21 15:50:04.000 - 2026-11-21 15:50:06.000]包含1条数据
    }

    public static class MyAggregateFunction implements AggregateFunction<User, Integer, String> {

        @Override
        public Integer createAccumulator() {
            System.out.println("创建累加器");
            return 0;
        }

        @Override
        public Integer add(User value, Integer accumulator) {
            System.out.println("调用add()方法");
            return accumulator + value.getMoney();
        }

        @Override
        public String getResult(Integer accumulator) {
            System.out.println("调用getResult()方法");
            System.out.printf("共有零花钱%d元%n", accumulator);
            return accumulator.toString();
        }

        @Override
        public Integer merge(Integer a, Integer b) {
            return null;
        }
    }

    public static class MyProcessFunction extends ProcessWindowFunction<String, String, String, TimeWindow> {

        @Override
        public void process(String s, ProcessWindowFunction<String, String, String, TimeWindow>.Context context, Iterable<String> elements, Collector<String> out) throws Exception {
            long count = elements.spliterator().estimateSize();
            String start = DateFormatUtils.format(context.window().getStart(), "yyyy-MM-dd HH:mm:ss.SSS");
            String end = DateFormatUtils.format(context.window().getEnd(), "yyyy-MM-dd HH:mm:ss.SSS");
            out.collect(String.format("%s窗口[%s - %s]包含%d条数据", s, start, end, count));
        }
    }
}

```



##### 1.6 其他 API

（1）触发器 Trigger

触发器可以看作执行窗口函数，即计算得到结果并输出的过程，不同窗口有各自对应的触发器实现

```java
dataStream.keyBy(...)
    .window(xxx)
    .trigger(new MyCustomizeTrigger())
```



（2）移除器 Evictor

主要用来定义移除某些数据的逻辑，不同窗口有各自对应的移除器实现

```java
dataStream.keyBy(...)
    .window(xxx)
    .evictor(new MyCustomizeEvictor())
```



#### 2. 时间语义

事件时间：数据产生的时间（Timestamp）

处理时间：数据被真正处理的时刻



#### 3. Watermark 水位线

##### 3.1 概念

在窗口处理过程中，可以基于数据的时间戳定义一个“逻辑时钟”，根据新到数据的时间戳来更新该时钟。在 Flink 中用来衡量事件时间进展的标记，就称为**水位线（Watermark）**，可以将它看作一条特殊的数据记录，即插入到数据流中的一个标记点，主要内容就是一个时间戳，用来指示当前的事件时间

（1）有序流中的水位线

当数据量较小时，按照数据产生的先后顺序，每条数据生成一个水位线；当数据量较大，且数据与数据间的间隔非常小时，一般会每隔一段时间生成一个水位线



（2）乱序流中的水位线

当数据量较小时，先判断时间戳是否比之前的大，再决定是否生成水位线；当数据量较大时，可以周期性的生成水位线，即取当前这批数据中最大的时间戳；当存在“迟到”的数据时，可以通过设置延迟时间参数，让窗口正确收集迟到的数据



（3）水位线的特性

- 水位线是插入到数据流中的一个标记
- 主要内容是时间戳，用于表示当前事件时间的进展
- 水位线基于数据的时间戳生成
- 水位线的时间戳单调递增
- 可以通过设置延迟时间来处理乱序数据
- 水位线 Watermark(t) 表示 t 之前的所有数据都已到齐，且 t' <= t



##### 3.2 水位线和窗口的工作原理

在 Flink 中，窗口不是固定的，它随数据的到来而动态创建（左闭右开），可以将数据流切割成有限大小的多个桶（bucket），每个数据都会分发到对应的桶中，当到达窗口结束时间时，就对每个桶中收集的数据进行计算处理，并关闭对应的窗口



##### 3.3 生成水位线

 （1）生成策略

在 Flink 中，`.assignTimestampsAndWatermarks()` 可以为流中的数据分配时间戳，并生成水位线来指示事件时间

```java
DataStream<Event> stream = env.addSource(new ClickSource());

DataStream<Event> withTimestampsAndWatermarks = stream.assignTimestampsAndWatermarks([watermark strategy]);
```

WatermarkStrategy 源码

```java
public interface WatermarkStrategy<T> extends TimestampAssignerSupplier<T>, WatermarkGeneratorSupplier<T>{

    // 从流中数据元素的某个字段中提取时间戳，并分配给元素（时间戳的分配是生成水位线的基础）
    @Override
    TimestampAssigner<T> createTimestampAssigner(TimestampAssignerSupplier.Context context);

    // 负责按照既定的方式，基于时间戳生成水位线
    @Override
    WatermarkGenerator<T> createWatermarkGenerator(WatermarkGeneratorSupplier.Context context);
}

```



（2）Flink 内置水位线

有序流

```java
package com.sw.flinkwordcountdemo.watermarker;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.commons.lang3.time.DateFormatUtils;
import org.apache.flink.api.common.eventtime.SerializableTimestampAssigner;
import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.datastream.SingleOutputStreamOperator;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.windowing.ProcessWindowFunction;
import org.apache.flink.streaming.api.windowing.assigners.TumblingEventTimeWindows;
import org.apache.flink.streaming.api.windowing.time.Time;
import org.apache.flink.streaming.api.windowing.windows.TimeWindow;
import org.apache.flink.util.Collector;

/**
 * @author：suaxi
 * @date：2026/11/29 15:18
 */
public class MonoWatermarkDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        DataStreamSource<User> data = env.fromElements(
                new User("1001", "孙笑川", "001", 1L),
                new User("1002", "刘波", "001", 2L),
                new User("2001", "药水哥", "003", 3L),
                new User("3001", "乌萨奇", "004", 4L),
                new User("3002", "小八", "004", 5L)
        );

        // 1. 定义 watermark 策略
        WatermarkStrategy<User> userWatermarkStrategy = WatermarkStrategy
                // 升序 watermark
                .<User>forMonotonousTimestamps()
                // 指定时间戳分配器
                .withTimestampAssigner(new SerializableTimestampAssigner<User>() {
                    @Override
                    public long extractTimestamp(User element, long recordTimestamp) {
                        return element.getTimestamp() * 1000L;
                    }
                });

        // 2. 指定 watermark 策略
        SingleOutputStreamOperator<User> userSingleOutputStreamOperator = data.assignTimestampsAndWatermarks(userWatermarkStrategy);

        userSingleOutputStreamOperator.keyBy(User::getClassNo)
                .window(TumblingEventTimeWindows.of(Time.seconds(2)))
                .process(new ProcessWindowFunction<User, Object, String, TimeWindow>() {
                    @Override
                    public void process(String s, ProcessWindowFunction<User, Object, String, TimeWindow>.Context context, Iterable<User> elements, Collector<Object> out) throws Exception {
                        long count = elements.spliterator().estimateSize();
                        String start = DateFormatUtils.format(context.window().getStart(), "yyyy-MM-dd HH:mm:ss.SSS");
                        String end = DateFormatUtils.format(context.window().getEnd(), "yyyy-MM-dd HH:mm:ss.SSS");
                        out.collect(String.format("%s窗口[%s - %s]包含%d条数据", s, start, end, count));
                    }
                })
                .print();
        env.execute();

        // 001窗口[1970-01-01 08:00:00.000 - 1970-01-01 08:00:02.000]包含1条数据
        // 001窗口[1970-01-01 08:00:02.000 - 1970-01-01 08:00:04.000]包含1条数据
        // 003窗口[1970-01-01 08:00:02.000 - 1970-01-01 08:00:04.000]包含1条数据
        // 004窗口[1970-01-01 08:00:04.000 - 1970-01-01 08:00:06.000]包含2条数据
    }
}

```



乱序流

```java
package com.sw.flinkwordcountdemo.watermarker;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.commons.lang3.time.DateFormatUtils;
import org.apache.flink.api.common.eventtime.SerializableTimestampAssigner;
import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.datastream.SingleOutputStreamOperator;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.windowing.ProcessWindowFunction;
import org.apache.flink.streaming.api.windowing.assigners.TumblingEventTimeWindows;
import org.apache.flink.streaming.api.windowing.time.Time;
import org.apache.flink.streaming.api.windowing.windows.TimeWindow;
import org.apache.flink.util.Collector;

import java.time.Duration;

/**
 * @author：suaxi
 * @date：2026/11/29 15:27
 */
public class OutOfOrdernessWatermarkDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        DataStreamSource<User> data = env.fromElements(
                new User("1001", "孙笑川", "001", 1L),
                new User("1002", "刘波", "001", 5L),
                new User("2001", "药水哥", "003", 2L),
                new User("3001", "乌萨奇", "004", 10L),
                new User("3002", "小八", "004", 7L)
        );

        // 1. 定义 watermark 策略
        WatermarkStrategy<User> userWatermarkStrategy = WatermarkStrategy
                // maxOutOfOrderness 最大乱序程度
                // 水位线时间戳 = 当前数据流中的最大时间戳 - 延迟时间
                .<User>forBoundedOutOfOrderness(Duration.ofSeconds(3))
                // 指定时间戳分配器
                .withTimestampAssigner(new SerializableTimestampAssigner<User>() {
                    @Override
                    public long extractTimestamp(User element, long recordTimestamp) {
                        return element.getTimestamp() * 1000L;
                    }
                });

        // 2. 指定 watermark 策略
        SingleOutputStreamOperator<User> userSingleOutputStreamOperator = data.assignTimestampsAndWatermarks(userWatermarkStrategy);

        userSingleOutputStreamOperator.keyBy(User::getClassNo)
                .window(TumblingEventTimeWindows.of(Time.seconds(2)))
                .process(new ProcessWindowFunction<User, Object, String, TimeWindow>() {
                    @Override
                    public void process(String s, ProcessWindowFunction<User, Object, String, TimeWindow>.Context context, Iterable<User> elements, Collector<Object> out) throws Exception {
                        long count = elements.spliterator().estimateSize();
                        String start = DateFormatUtils.format(context.window().getStart(), "yyyy-MM-dd HH:mm:ss.SSS");
                        String end = DateFormatUtils.format(context.window().getEnd(), "yyyy-MM-dd HH:mm:ss.SSS");
                        out.collect(String.format("%s窗口[%s - %s]包含%d条数据", s, start, end, count));
                    }
                })
                .print();

        // 001窗口[1970-01-01 08:00:00.000 - 1970-01-01 08:00:02.000]包含1条数据
        // 003窗口[1970-01-01 08:00:02.000 - 1970-01-01 08:00:04.000]包含1条数据
        // 001窗口[1970-01-01 08:00:04.000 - 1970-01-01 08:00:06.000]包含1条数据
        // 004窗口[1970-01-01 08:00:06.000 - 1970-01-01 08:00:08.000]包含1条数据
        // 004窗口[1970-01-01 08:00:10.000 - 1970-01-01 08:00:12.000]包含1条数据
        env.execute();
    }
}

```



##### 3.4 自定义水位线生成器

（1）周期性水位线生成器（Periodic Generator）

根据 `onEnvent()` 方法判断输入数据源（事件）中的最大时间戳，在 `onPeriodicEmit()` 方法中设置（触发）水位线

```java
package com.sw.flinkwordcountdemo.watermarker;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.commons.lang3.time.DateFormatUtils;
import org.apache.flink.api.common.eventtime.*;
import org.apache.flink.shaded.jackson2.org.yaml.snakeyaml.events.Event;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.datastream.SingleOutputStreamOperator;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.windowing.ProcessWindowFunction;
import org.apache.flink.streaming.api.windowing.assigners.TumblingEventTimeWindows;
import org.apache.flink.streaming.api.windowing.time.Time;
import org.apache.flink.streaming.api.windowing.windows.TimeWindow;
import org.apache.flink.util.Collector;

import java.time.Duration;

/**
 * @author：suaxi
 * @date：2026/11/29 22:48
 */
public class CustomizePeriodicWatermarkDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        DataStreamSource<User> data = env.fromElements(
                new User("1001", "孙笑川", "001", 1L),
                new User("1002", "刘波", "001", 5L),
                new User("2001", "药水哥", "003", 2L),
                new User("3001", "乌萨奇", "004", 10L),
                new User("3002", "小八", "004", 7L)
        );

        // 1. 定义 watermark 策略
        WatermarkStrategy<User> userWatermarkStrategy = WatermarkStrategy
                // 自定义周期性水位线生成器
                .<User>forGenerator((ctx) -> new MyPeriodicWatermark(2000L))
                // 指定时间戳分配器
                .withTimestampAssigner(new SerializableTimestampAssigner<User>() {
                    @Override
                    public long extractTimestamp(User element, long recordTimestamp) {
                        return element.getTimestamp() * 1000L;
                    }
                });

        // 2. 指定 watermark 策略
        SingleOutputStreamOperator<User> userSingleOutputStreamOperator = data.assignTimestampsAndWatermarks(userWatermarkStrategy);

        userSingleOutputStreamOperator.keyBy(User::getClassNo)
                .window(TumblingEventTimeWindows.of(Time.seconds(2)))
                .process(new ProcessWindowFunction<User, Object, String, TimeWindow>() {
                    @Override
                    public void process(String s, ProcessWindowFunction<User, Object, String, TimeWindow>.Context context, Iterable<User> elements, Collector<Object> out) throws Exception {
                        long count = elements.spliterator().estimateSize();
                        String start = DateFormatUtils.format(context.window().getStart(), "yyyy-MM-dd HH:mm:ss.SSS");
                        String end = DateFormatUtils.format(context.window().getEnd(), "yyyy-MM-dd HH:mm:ss.SSS");
                        out.collect(String.format("%s窗口[%s - %s]包含%d条数据", s, start, end, count));
                    }
                })
                .print();
        env.execute();

        // 调用onEvent方法，当前最大时间戳为：9223372036854773807
        // 调用onEvent方法，当前最大时间戳为：9223372036854773807
        // 调用onEvent方法，当前最大时间戳为：9223372036854773807
        // 调用onEvent方法，当前最大时间戳为：9223372036854773807
        // 调用onEvent方法，当前最大时间戳为：9223372036854773807
        // 调用onPeriodicEmit，watermark = 9223372036854771806
        // 001窗口[1970-01-01 08:00:00.000 - 1970-01-01 08:00:02.000]包含1条数据
        // 003窗口[1970-01-01 08:00:02.000 - 1970-01-01 08:00:04.000]包含1条数据
        // 001窗口[1970-01-01 08:00:04.000 - 1970-01-01 08:00:06.000]包含1条数据
        // 004窗口[1970-01-01 08:00:06.000 - 1970-01-01 08:00:08.000]包含1条数据
        // 004窗口[1970-01-01 08:00:10.000 - 1970-01-01 08:00:12.000]包含1条数据
    }

    public static class MyPeriodicWatermark implements WatermarkGenerator<User> {

        private Long delayTimestamp;
        private Long maxTimestamp;

        public MyPeriodicWatermark(Long delayTimestamp) {
            this.delayTimestamp = delayTimestamp;
            this.maxTimestamp = Long.MIN_VALUE - delayTimestamp - 1;
        }

        @Override
        public void onEvent(User event, long eventTimestamp, WatermarkOutput output) {
            maxTimestamp = Math.max(eventTimestamp, maxTimestamp);
            System.out.println("调用onEvent方法，当前最大时间戳为：" + maxTimestamp);
        }

        @Override
        public void onPeriodicEmit(WatermarkOutput output) {
            output.emitWatermark(new Watermark(maxTimestamp - delayTimestamp - 1));
            System.out.println("调用onPeriodicEmit，watermark = " + (maxTimestamp - delayTimestamp - 1));
        }
    }
}

```



（2）断点式水位线生成器（Punctuated Genrator）

该方式会不停地检测 `onEvent()` 事件，当发现带有水位线信息的事件时，就设置（触发）水位线

```java
package com.sw.flinkwordcountdemo.watermarker;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.commons.lang3.time.DateFormatUtils;
import org.apache.flink.api.common.eventtime.*;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.datastream.SingleOutputStreamOperator;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.windowing.ProcessWindowFunction;
import org.apache.flink.streaming.api.windowing.assigners.TumblingEventTimeWindows;
import org.apache.flink.streaming.api.windowing.time.Time;
import org.apache.flink.streaming.api.windowing.windows.TimeWindow;
import org.apache.flink.util.Collector;

/**
 * @author：suaxi
 * @date：2026/11/29 23:00
 */
public class CustomizePunctuatedWatermarkDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        DataStreamSource<User> data = env.fromElements(
                new User("1001", "孙笑川", "001", 1L),
                new User("1002", "刘波", "001", 5L),
                new User("2001", "药水哥", "003", 2L),
                new User("3001", "乌萨奇", "004", 10L),
                new User("3002", "小八", "004", 7L)
        );

        // 1. 定义 watermark 策略
        WatermarkStrategy<User> userWatermarkStrategy = WatermarkStrategy
                // 自定义断点式水位线生成器
                .<User>forGenerator((ctx) -> new MyPeriodicWatermark(2000L))
                // 指定时间戳分配器
                .withTimestampAssigner(new SerializableTimestampAssigner<User>() {
                    @Override
                    public long extractTimestamp(User element, long recordTimestamp) {
                        return element.getTimestamp() * 1000L;
                    }
                });

        // 2. 指定 watermark 策略
        SingleOutputStreamOperator<User> userSingleOutputStreamOperator = data.assignTimestampsAndWatermarks(userWatermarkStrategy);

        userSingleOutputStreamOperator.keyBy(User::getClassNo)
                .window(TumblingEventTimeWindows.of(Time.seconds(2)))
                .process(new ProcessWindowFunction<User, Object, String, TimeWindow>() {
                    @Override
                    public void process(String s, ProcessWindowFunction<User, Object, String, TimeWindow>.Context context, Iterable<User> elements, Collector<Object> out) throws Exception {
                        long count = elements.spliterator().estimateSize();
                        String start = DateFormatUtils.format(context.window().getStart(), "yyyy-MM-dd HH:mm:ss.SSS");
                        String end = DateFormatUtils.format(context.window().getEnd(), "yyyy-MM-dd HH:mm:ss.SSS");
                        out.collect(String.format("%s窗口[%s - %s]包含%d条数据", s, start, end, count));
                    }
                })
                .print();
        env.execute();

        // 调用onEvent方法，当前最大时间戳为：9223372036854773807watermark = 9223372036854771806
        // 调用onEvent方法，当前最大时间戳为：9223372036854773807watermark = 9223372036854771806
        // 调用onEvent方法，当前最大时间戳为：9223372036854773807watermark = 9223372036854771806
        // 调用onEvent方法，当前最大时间戳为：9223372036854773807watermark = 9223372036854771806
        // 调用onEvent方法，当前最大时间戳为：9223372036854773807watermark = 9223372036854771806
        // 001窗口[1970-01-01 08:00:00.000 - 1970-01-01 08:00:02.000]包含1条数据
    }

    public static class MyPeriodicWatermark implements WatermarkGenerator<User> {

        private Long delayTimestamp;
        private Long maxTimestamp;

        public MyPeriodicWatermark(Long delayTimestamp) {
            this.delayTimestamp = delayTimestamp;
            this.maxTimestamp = Long.MIN_VALUE - delayTimestamp - 1;
        }

        @Override
        public void onEvent(User event, long eventTimestamp, WatermarkOutput output) {
            maxTimestamp = Math.max(eventTimestamp, maxTimestamp);
            output.emitWatermark(new Watermark(maxTimestamp - delayTimestamp - 1));
            System.out.println("调用onEvent方法，当前最大时间戳为：" + maxTimestamp + "watermark = " + (maxTimestamp - delayTimestamp - 1));
        }

        @Override
        public void onPeriodicEmit(WatermarkOutput output) {
        }
    }
}

```



（3）在数据源中设置

```java
env
    .fromSource(data, WatermarkStrategy.forBoundedOutOfOrderness(Duration.ofSeconds(3)), "data-generator")
    .print();
```

注：在数据源中设置了之后，就不能再使用 `assignTimestampsAndWatermarks()` 再次设置了，只能二选一



##### 3.5 水位线的传递

![3.3.5水位线的传递](static/5.时间和窗口/3.3.5水位线的传递.png)

在流处理任务中，上游任务处理完水位线、事件时间更新后，要把当前水位线广播给下游子任务，当一个任务接收到多个上游并行任务传递的水位线时，会以最小的事件时间作为当前任务的事件时钟，即：**每个任务都以处理完之前所有数据为标准来确定自己的事件时钟**



##### 3.6 迟到数据的处理

（1）推迟水印推进

```java
// 在水印产生时，设置乱序容忍度，将计算窗口延迟执行，尽可能为乱序数据争取更多的时间进入窗口
WatermarkStrategy.forBoundedOutOfOrderness(Duration.ofSeconds(5));
```



（2）窗口延迟关闭

允许迟到只能运用在 evenTime 事件时间窗口中

```java
// 当窗口计算出发后，并不会立即关闭窗口，在指定延迟时间内，每来一条迟到数据，就触发一次计算（增量），只到窗口关闭（达到结束时间 + 延迟关闭时间）
dataStream
    .window(TumblingEventTimeWindows.of(Time.seconds(5)))
    .allowedLateness(Time.seconds(3))
```



（3）使用侧流接收迟到数据

```java
package com.sw.flinkwordcountdemo.watermarker;

import com.sw.flinkwordcountdemo.pojo.User;
import org.apache.commons.lang3.time.DateFormatUtils;
import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.api.common.typeinfo.Types;
import org.apache.flink.streaming.api.datastream.DataStreamSource;
import org.apache.flink.streaming.api.datastream.SingleOutputStreamOperator;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.windowing.ProcessWindowFunction;
import org.apache.flink.streaming.api.windowing.assigners.TumblingEventTimeWindows;
import org.apache.flink.streaming.api.windowing.time.Time;
import org.apache.flink.streaming.api.windowing.windows.TimeWindow;
import org.apache.flink.util.Collector;
import org.apache.flink.util.OutputTag;

import java.time.Duration;

/**
 * 使用侧流接收迟到数据 demo
 *
 * @author：suaxi
 * @date：2026/12/6 21:17
 */
public class WatermarkSideOutputLateDemo {
    public static void main(String[] args) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1)
                .getConfig()
                .setAutoWatermarkInterval(50L);

        DataStreamSource<User> data = env.fromElements(
                new User("1001", "孙笑川", "001", 1L),
                new User("1002", "刘波", "001", 6L),
                new User("2001", "药水哥", "003", 3L),
                new User("2002", "冬泳怪鸽", "003", 4L),
                new User("3001", "乌萨奇", "004", 4L),
                new User("3002", "小八", "004", 7L)
        );

        WatermarkStrategy<User> wm = WatermarkStrategy
                .<User>forBoundedOutOfOrderness(Duration.ofMillis(200))
                .withTimestampAssigner(((element, recordTimestamp) -> element.getTimestamp() * 1000L));

        SingleOutputStreamOperator<User> userSingleOutputStreamOperator = data.assignTimestampsAndWatermarks(wm);

        // 定义侧流
        OutputTag<User> outputTag = new OutputTag<>("late-data", Types.POJO(User.class));

        SingleOutputStreamOperator<Object> process = userSingleOutputStreamOperator
                .map(user -> {
                    // 模拟迟到数据
                    Thread.sleep(500);
                    return user;
                })
                .keyBy(User::getClassNo)
                .window(TumblingEventTimeWindows.of(Time.milliseconds(200)))
                .allowedLateness(Time.milliseconds(100))
                .sideOutputLateData(outputTag)
                .process(new ProcessWindowFunction<User, Object, String, TimeWindow>() {
                    @Override
                    public void process(String s, ProcessWindowFunction<User, Object, String, TimeWindow>.Context context, Iterable<User> elements, Collector<Object> out) throws Exception {
                        long count = elements.spliterator().estimateSize();
                        String start = DateFormatUtils.format(context.window().getStart(), "yyyy-MM-dd HH:mm:ss.SSS");
                        String end = DateFormatUtils.format(context.window().getEnd(), "yyyy-MM-dd HH:mm:ss.SSS");
                        out.collect(String.format("%s窗口[%s - %s]包含%d条数据", s, start, end, count));
                    }
                });

        process.print();
        process.getSideOutput(outputTag).printToErr("侧流中接收的迟到数据");
        env.execute();

        // 001窗口[1970-01-01 08:00:01.000 - 1970-01-01 08:00:01.200]包含1条数据
        // 侧流中接收的迟到数据> User{id='2001', username='药水哥', classNo='003', money=null, timestamp=3}
        // 侧流中接收的迟到数据> User{id='2002', username='冬泳怪鸽', classNo='003', money=null, timestamp=4}
        // 侧流中接收的迟到数据> User{id='3001', username='乌萨奇', classNo='004', money=null, timestamp=4}
        // 001窗口[1970-01-01 08:00:06.000 - 1970-01-01 08:00:06.200]包含1条数据
        // 004窗口[1970-01-01 08:00:07.000 - 1970-01-01 08:00:07.200]包含1条数据
    }
}

```



#### 4. 基于时间的合流

##### 4.1 窗口联结（Window Join）

在窗口联结算子中，可以定义时间窗口，并根据 key 分组将两条流中的数据进行配对处理

```java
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

```



##### 4.2 间隔联结（Interval Join）

根据流中的每条数据，开辟该条数据事件时间前后的一段间隔，看这期间有没有来自另一条流与之相匹配的数据，注：间隔联结目前只支持事件事件语义场景

![4.2间隔联结](static/5.时间和窗口/4.2间隔联结.png)

```java
package com.sw.flinkwordcountdemo.join;

import org.apache.flink.api.common.eventtime.WatermarkStrategy;
import org.apache.flink.api.java.tuple.Tuple2;
import org.apache.flink.api.java.tuple.Tuple3;
import org.apache.flink.streaming.api.datastream.SingleOutputStreamOperator;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.streaming.api.functions.co.ProcessJoinFunction;
import org.apache.flink.streaming.api.windowing.time.Time;
import org.apache.flink.util.Collector;

/**
 * 间隔联结 interval join
 *
 * @author：suaxi
 * @date：2026/12/7 22:55
 */
public class IntervalJoinDemo {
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

        data1.keyBy(item -> item.f0)
                .intervalJoin(data2.keyBy(item -> item.f0))
                .between(Time.seconds(-2), Time.seconds(2)) // 指定 lowerBound、upperBound
                .process(new ProcessJoinFunction<Tuple2<String, Integer>, Tuple3<String, Integer, Integer>, String>() {
                    @Override
                    public void processElement(Tuple2<String, Integer> left, Tuple3<String, Integer, Integer> right, ProcessJoinFunction<Tuple2<String, Integer>, Tuple3<String, Integer, Integer>, String>.Context ctx, Collector<String> out) throws Exception {
                        out.collect(left + " join " + right);
                    }
                }).print();
        env.execute();

        // (a,1) join (a,1,5)
        // (a,1) join (a,3,8)
        // (a,3) join (a,1,5)
        // (a,3) join (a,3,8)
        // (a,1) join (a,2,6)
        // (a,3) join (a,2,6)
        // (b,4) join (b,4,6)
        // (c,2) join (c,2,3)
        // (c,2) join (c,3,5)
    }
}

```

注：对于迟到数据的处理，可通过 `.sideOutputLeftLateData()`、`.sideOutputRightLateData()` 方法将左/右流迟到数据收集到对应的侧流中



### 六、处理函数

#### 1. 基本处理函数

ProcessFunction 源码：

```java
public abstract class ProcessFunction<I, O> extends AbstractRichFunction {

    private static final long serialVersionUID = 1L;

    // 用于处理流元素，定义核心逻辑
    public abstract void processElement(I value, Context ctx, Collector<O> out) throws Exception;

    // 通过 TimeService 注册定时服务
    public void onTimer(long timestamp, OnTimerContext ctx, Collector<O> out) throws Exception {}

    public abstract class Context {

        public abstract Long timestamp();

        public abstract TimerService timerService();

        public abstract <X> void output(OutputTag<X> outputTag, X value);
    }


    public abstract class OnTimerContext extends Context {
        public abstract TimeDomain timeDomain();
    }
}
```



Flink 提供了8个不同的处理函数：

- ProcessFunction：基于 DataStream 直接调用 .process() 方法作为参数传入

- KeyedProcessFunction：对流数据按 key 分组后的处理函数，基于 KeyedStream 调用 .process() 方法作为参数传入
- ProcessWindowFunction：基于 WindowStream 调用 .process() 方法作为参数传入
- CoProcessFunction：合并流之后的处理函数，基于 ConnectedStream 调用 .process() 方法作为参数传入
- ProcessJoinFunction：间隔联结两条流后的处理函数，基于 IntervalJoined 调用 .process() 方法作为参数传入
- BroadcastProcessFuntion：广播连接流处理函数，基于 BroadcatConnectedStream  调用 .process() 方法作为参数传入（广播连接流是一个未进行 keyBy 的 DataStream 与 BroadcastStream 做连接后的产物）
- KeyedBroadcastProcessFunction：按 key 分区的广播连接流处理函数，同样是基于 BroadcastConnectedStream 调用 .process() 方法作为参数传入



#### 2. 按键分区处理函数

只有 KeyedStream 才支持使用 TimeService 设置定时器操作，TimeService 的实现分为基于处理时间、事件事件两类，对应的子方法为获取当前时间、注册定时器、删除定时器，对于每个 key 和时间戳，Flink 底层最多只有一个定时器，可以多次注册，但最终生效的有且仅有一个

```java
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

```



#### 3. 窗口处理函数

对于复杂的、需要窗口信息和额外状态的业务场景，可以使用窗口/全窗口函数（将数据全部收集到窗口内，再根据窗口出发时间进行统一计算处理）

以 ProcessWindowFunction 源码为例：

```java
public abstract class ProcessWindowFunction<IN, OUT, KEY, W extends Window>
        extends AbstractRichFunction {

    private static final long serialVersionUID = 1L;

    // process 处理方法
    public abstract void process(
            KEY key, Context context, Iterable<IN> elements, Collector<OUT> out) throws Exception;

    // 窗口关闭时清除上下文中业务场景对应状态的数据
    public void clear(Context context) throws Exception {}

    public abstract class Context implements java.io.Serializable {
        public abstract W window();

        public abstract long currentProcessingTime();

        public abstract long currentWatermark();

        public abstract KeyedStateStore windowState();

        public abstract KeyedStateStore globalState();

        public abstract <X> void output(OutputTag<X> outputTag, X value);
    }
}
```

注：

- 窗口处理函数按批处理数据，没有 TimeService 定时器的概念
- 自定义窗口状态时，必须在 clear() 方法中显示清除，避免内存溢出
- ProcessAllWindowFunction 函数处理全部数据，没有按 key 分组的前置操作 



#### 4. 侧输出流

处理函数还可以通过上下文将数据放到侧输出流进行输出，即分流操作

```java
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

```



### 七、状态管理

#### 1. 概念

在 Flink 中，算子任务可分为无状态、有状态两种，无状态算子任务根据输入数据直接转换输出结果（如：filter、map、flatMap），计算时不依赖其他数据，有状态算子任务除输入数据外，还需根据“状态”进行计算（如：聚合算子、窗口算子）



#### 2. 状态的分类

##### 2.1 托管状态和原始状态

托管状态（Managed State）：由 Flink 统一管理（包括状态的存储、访问、故障恢复、重组等）

原始状态（Raw State）：根据业务场景自定义（需开发者自行维护状态的生命周期、序列化、故障恢复等）



##### 2.2 算子状态和按键分区状态

算子状态（Operator State）：状态的作用范围在当前算子的任务实例内，即只对当前并行子任务实例有效

按键分区状态（Keyed State）：根据输入流数据中的 key 进行状态的维护和访问

每个并行子任务维护对应的状态，算子的子任务之间状态不共享



#### 3. 按键分区状态

以 key 为作用范围进行隔离，通过运行时上下文访问 Keyed State 之前必须先执行 keyBy 分区



##### 3.1 值状态

```java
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

```



##### 3.2 列表状态

```java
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

```



##### 3.3 Map 状态

```java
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

```



##### 3.4 归约状态

```java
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

```



##### 3.5 聚合状态

```java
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

```



##### 3.6 状态 TTL

在不方便直接使用 `clear()` 清除方法的业务场景下，可以给状态设置一个 TTL（time-to-live），当状态在内存中的时间超过指定 TTL 时，底层自动执行清除，当状态创建时，失效时间 = 当前时间 + TTL，再配合对状态访问、修改的策略更新失效时间

```java
// 1. 创建 TTL 配置
StateTtlConfig ttlConfig = StateTtlConfig
    // 设置 TTL
    .newBuilder(Time.seconds(10))
    // 设置更新策略
    // OnCreateAndWrite 创建和写入时更新（续期TTL）
    // OnReadAndWrite 读取和写入时更新（续期TTL）
    .setUpdateType(StateTtlConfig.UpdateType.OnCreateAndWrite)
    // 设置过期状态可见性
    // 状态过期后不一定会马上执行清理，默认值为从不返回过期状态
    .setStateVisibility(StateTtlConfig.StateVisibility.NeverReturnExpired)
    .build();

ValueStateDescriptor<String> stateDescriptor = new ValueStateDescriptor<>("value-state", String.class);

// 2. 通过状态描述器启用 TTL
stateDescriptor.enableTimeToLive(ttlConfig);

```



#### 4. 算子状态

##### 4.1 概念

算子状态（Operator State）就是一个算子并行实例上定义的状态，作用范围限定于当前算子任务，不同 key 的数据被分发到同一个并行子任务时，就会访问到同一个 Operator State，一般用于 Source、Sink 等与外部系统交互的算子上，当算子的并行度发生变化时，算子状态支持在并行的算子任务之间重组分配



##### 4.2 列表状态

当算子并行度进行缩放调整时，列表状态（ListState）中的所有元素会被统一收集起来，再均匀地分配（轮询方式）给所有并行任务，这种方式也叫平均分割重组（even-split redistribution）

```java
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

```



##### 4.3 联合列表状态

与 ListState 类似，联合列表状态（UnionListState）也会将状态表示为一个列表，在并行度调整时，它会将完整的列表广播到调整后的并行任务，即每个子任务拿到的都是完整的状态列表数据，这种方式称为联合重组（union redistribution），注：列表状态分割重组时是轮询分发给调整后的子任务

```java
ListStateDescriptor<Integer> stateDescriptor = new ListStateDescriptor<>("union-list-state", Types.INT);
state = context.getOperatorStateStore().getUnionListState(stateDescriptor);
```



##### 4.4 广播状态

广播状态（BroadcastState）模式下，算子并行子任务会保持同一份全局状态，在进行并行度缩放调整时，广播状态在不同的并行任务之间进行复制操作

```java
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

```



#### 5 状态后端

在 Flink 中，状态的存储、访问、维护由一个可插拔的组件决定，即状态后端（State Backends），它主要负责本地状态的存储方式和位置



##### 5.1 分类

（1）哈希表状态后端（HashMapStateBackend）

将状态放在内存中（保存在 TaskManager 的 jvm 堆上）



（2）内嵌 RocksDB 状态后端（EmbeddedRocksDBStateBackend）

RocksDB 持久化存储 key-value 键值对数据，会默认将状态存储在 TaskManager 所在节点，它按异步快照执行，不会因保存检查点而阻塞数据的处理，同时提供增量保存检查点的机制



##### 5.2 状态后端的配置

（1）默认配置

flink-conf.yaml

```yaml
#
# Supported backends are 'hashmap', 'rocksdb', or the
# <class-name-of-factory>.
#
# state.backend.type: hashmap

# Directory for checkpoints filesystem, when using any of the default bundled
# state backends.
#
# state.checkpoints.dir: hdfs://namenode-host:port/flink-checkpoints

# Default target directory for savepoints, optional.
#
# state.savepoints.dir: hdfs://namenode-host:port/flink-savepoints

# Flag to enable/disable incremental checkpoints for backends that
# support incremental checkpoints (like the RocksDB state backend).
#
# state.backend.incremental: false
```



（2）为每个作业单独配置

```java
StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
// hashmap
// env.setStateBackend(new HashMapStateBackend());

// rocksDB
env.setStateBackend(new EmbeddedRocksDBStateBackend());
```

注：除了代码方式，还可以通过提交参数来配置；

通过代码配置使用 rocksDB 方式时，需要添加对应的依赖，命令行方式不需要，FLink 发行版中已包含

```xml
<dependency>
    <groupId>org.apache.flink</groupId>
    <artifactId>flink-statebackend-rocksdb</artifactId>
    <version>${flink.version}</version>
</dependency>
```

