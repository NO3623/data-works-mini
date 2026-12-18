package com.dwm.monitor;

import com.dwm.connection.ClusterConnection;

/** HS2 堆压力探针抽象：默认实现经 HiveServer2 Web UI JMX HTTP 读取，测试用 stub 替换。 */
public interface Hs2HeapProbe {

    HeapSample sample(ClusterConnection connection);
}
