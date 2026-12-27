package top.hcode.hoj.manager.oj.ai;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class KnowledgeQueryNormalizerTest {
    @Test
    void expandsColloquialAlgorithmDescriptionsWithCanonicalHints() {
        String bs = KnowledgeQueryNormalizer.expandForRetrieval("在有序数组里每次砍掉一半区间找临界值，怎么写才不会卡在原地转圈");
        assertTrue(bs.contains("二分查找"));
        assertTrue(bs.contains("二分答案"));

        String topo = KnowledgeQueryNormalizer.expandForRetrieval("怎么不断删掉没有前置依赖的任务点，并据此判断一张有向图里存不存在回路");
        assertTrue(topo.contains("拓扑排序"));
        assertTrue(topo.contains("Kahn"));

        String lca = KnowledgeQueryNormalizer.expandForRetrieval("一棵有根树上给两个点，如何用二的幂次祖先数组在对数时间内找到它们最近的共同祖先");
        assertTrue(lca.contains("倍增"));
        assertTrue(lca.contains("LCA"));

        String inv = KnowledgeQueryNormalizer.expandForRetrieval("在取模运算里做除法时，当模数是质数应该怎么把除法转化成乘法");
        assertTrue(inv.contains("乘法逆元"));
        assertTrue(inv.contains("费马小定理"));
    }

    @Test
    void doesNotRedundantlyExpandQueriesAlreadyNamingCanonicalTerm() {
        String alreadyBs = "二分查找向上取整模板怎么写，防止死循环";
        assertEquals(alreadyBs, KnowledgeQueryNormalizer.expandForRetrieval(alreadyBs));

        String alreadyTopo = "拓扑排序 Kahn 算法如何用队列检测有向图环";
        assertEquals(alreadyTopo, KnowledgeQueryNormalizer.expandForRetrieval(alreadyTopo));

        String alreadyLca = "倍增求最近公共祖先 LCA 预处理和查询步骤";
        assertEquals(alreadyLca, KnowledgeQueryNormalizer.expandForRetrieval(alreadyLca));
    }

    @Test
    void leavesAllNegativeAndBoundaryQueriesUntouched() {
        List<String> negatives = Arrays.asList(
                "今天成都天气怎么样适合穿什么衣服",
                "帮我写一份请假条和实习周报",
                "红烧肉怎么做才能软烂入味",
                "推荐一部好看的科幻电影",
                "宿舍空调故障报修电话是多少",
                "篮球比赛三步上篮犯规规则是什么",
                "如何在 Photoshop 中抠出人像头发",
                "股票 K 线均线金叉怎么看",
                "Vue 3 中 reactive 和 ref 的响应式 Proxy 依赖收集原理有什么区别",
                "MySQL InnoDB 的 MVCC 机制下可重复读隔离级别是如何通过间隙锁解决幻读的",
                "Linux 内核 epoll 的水平触发 LT 和边缘触发 ET 在非阻塞 IO 下有什么区别",
                "Transformer 自注意力机制为什么要对 QK 点积结果除以根号 dk",
                "TCP 四次挥手中主动关闭方为什么要在 TIME_WAIT 状态等待 2MSL",
                "Docker 容器镜像联合文件系统 overlay2 的 lowerdir 和 upperdir 工作原理",
                "Spring Framework 如何利用三级缓存解决构造器注入以外的 Bean 循环依赖",
                "Kubernetes 调度器里的污点 Taint 和容忍 Toleration 匹配规则是什么",
                "TLS 1.3 相比 TLS 1.2 如何把完整握手延迟缩短到 1-RTT",
                "操作系统虚拟内存分页管理中 TLB 快表缺失后的多级页表遍历过程"
        );
        for (String q : negatives) {
            assertEquals(q, KnowledgeQueryNormalizer.expandForRetrieval(q), "Should not expand: " + q);
        }
    }
}
