// Simplified Chinese, English, Traditional Chinese (if different), equivalent names.
const translations = [
  ['算法基础', 'Algorithm Fundamentals', '演算法基礎'],
  ['基础算法', 'Basic Algorithms', '基礎演算法'],
  ['基础与模拟', 'Fundamentals and Simulation', '基礎與模擬'],
  ['复杂度分析', 'Complexity Analysis', '複雜度分析', ['complexity']],
  ['模拟', 'Simulation', '模擬'],
  ['模拟', 'Implementation', '模擬', ['实现', '實作']],
  ['枚举', 'Enumeration', '枚舉', ['枚举算法']],
  ['暴力枚举', 'Brute Force', '暴力枚舉', ['暴力', '穷举']],
  ['排序', 'Sorting', null, ['sortings']],
  ['二分', 'Binary Search', null, ['二分查找', '二分搜尋']],
  ['三分查找', 'Ternary Search', '三分搜尋', ['三分']],
  ['前缀和与差分', 'Prefix Sums and Differences', '前綴和與差分'],
  ['前缀和', 'Prefix Sum', '前綴和', ['prefix sums']],
  ['差分', 'Difference Array'],
  ['双指针', 'Two Pointers', '雙指標', ['雙指針']],
  ['双指针与滑动窗口', 'Two Pointers and Sliding Windows', '雙指標與滑動視窗'],
  ['贪心', 'Greedy', '貪心'],
  ['分治', 'Divide and Conquer'],
  ['构造', 'Constructive Algorithms', '構造', ['构造算法']],
  ['位运算', 'Bit Manipulation', '位元運算'],
  ['位掩码', 'Bitmasks', '位元遮罩', ['bitmask']],
  ['随机化', 'Randomization', '隨機化', ['randomized']],
  ['折半搜索', 'Meet-in-the-Middle', '折半搜尋', ['meet in the middle']],

  ['搜索基础', 'Search Fundamentals', '搜尋基礎'],
  ['搜索', 'Search', '搜尋'],
  ['深度优先搜索', 'Depth-First Search', '深度優先搜尋', ['dfs', 'depth first search', '深搜']],
  ['广度优先搜索', 'Breadth-First Search', '廣度優先搜尋', ['bfs', 'breadth first search', '广搜']],
  ['深度优先搜索及相关算法', 'DFS and Similar', '深度優先搜尋及相關演算法'],
  ['回溯与剪枝', 'Backtracking and Pruning', '回溯與剪枝'],
  ['回溯', 'Backtracking'],
  ['双向搜索', 'Bidirectional Search', '雙向搜尋'],
  ['迭代加深', 'Iterative Deepening'],
  ['启发式搜索', 'Heuristic Search', '啟發式搜尋'],
  ['A* 搜索', 'A* Search', 'A* 搜尋', ['a*', 'astar']],
  ['精确覆盖与舞蹈链', 'Exact Cover and Dancing Links', '精確覆蓋與舞蹈鏈'],
  ['舞蹈链', 'Dancing Links', '舞蹈鏈', ['dlx']],

  ['动态规划基础', 'Dynamic Programming Fundamentals', '動態規劃基礎'],
  ['动态规划', 'Dynamic Programming', '動態規劃', ['dp']],
  ['背包 DP', 'Knapsack DP', null, ['knapsack', '背包问题', '背包dp']],
  ['线性 DP', 'Linear DP', '線性 DP'],
  ['区间 DP', 'Interval DP', '區間 DP'],
  ['树形 DP', 'Tree DP', '樹形 DP'],
  ['状态压缩 DP', 'Bitmask DP', '狀態壓縮 DP', ['状压dp']],
  ['数位 DP', 'Digit DP', '數位 DP'],
  ['概率与期望 DP', 'Probability and Expectation DP', '機率與期望 DP', ['probability dp']],
  ['计数 DP', 'Counting DP', '計數 DP'],
  ['DAG 上的 DP', 'DP on DAGs', null, ['dag dp']],
  ['DP 优化', 'DP Optimization', 'DP 最佳化'],
  ['斜率优化', 'Convex Hull Trick', '斜率最佳化'],
  ['四边形不等式优化', 'Quadrangle Inequality Optimization', '四邊形不等式最佳化'],

  ['数据结构基础', 'Data Structure Fundamentals', '資料結構基礎'],
  ['数据结构', 'Data Structures', '資料結構', ['data structure']],
  ['栈与队列', 'Stacks and Queues', '堆疊與佇列', ['stack and queue']],
  ['栈', 'Stack', '堆疊'],
  ['队列', 'Queue', '佇列'],
  ['堆与优先队列', 'Heaps and Priority Queues', '堆積與優先佇列'],
  ['堆', 'Heap', '堆積'],
  ['优先队列', 'Priority Queue', '優先佇列'],
  ['并查集', 'Disjoint Set Union', '並查集', ['dsu']],
  ['树状数组', 'Fenwick Tree', '樹狀陣列', ['bit', 'binary indexed tree']],
  ['线段树', 'Segment Tree', '線段樹'],
  ['ST 表', 'Sparse Table'],
  ['区间最小值查询', 'Range Minimum Query', '區間最小值查詢', ['rmq']],
  ['平衡树', 'Balanced Trees', '平衡樹', ['balanced tree']],
  ['树堆', 'Treap', '樹堆'],
  ['伸展树', 'Splay Tree', '伸展樹', ['splay']],
  ['可持久化数据结构', 'Persistent Data Structures', '可持久化資料結構'],
  ['主席树', 'Persistent Segment Tree', '主席樹'],
  ['树链剖分', 'Heavy-Light Decomposition', '樹鏈剖分', ['heavy light decomposition', 'hld']],
  ['动态树', 'Dynamic Trees', '動態樹'],
  ['链切树', 'Link-Cut Tree', '鏈切樹', ['link cut tree', 'lct']],
  ['莫队算法', "Mo's Algorithm", '莫隊演算法', ['mo algorithm']],
  ['分块', 'Square Root Decomposition', '分塊', ['sqrt decomposition']],

  ['图论基础', 'Graph Theory Fundamentals', '圖論基礎'],
  ['图论', 'Graph Theory', '圖論', ['graphs']],
  ['图的遍历', 'Graph Traversal', '圖的走訪'],
  ['树与倍增', 'Trees and Binary Lifting', '樹與倍增'],
  ['树', 'Trees', '樹'],
  ['倍增', 'Binary Lifting'],
  ['最短路', 'Shortest Paths', null, ['shortest path']],
  ['Dijkstra 算法', 'Dijkstra’s Algorithm', 'Dijkstra 演算法', ['dijkstra']],
  ['SPFA 算法', 'SPFA', 'SPFA 演算法'],
  ['最小生成树', 'Minimum Spanning Tree', '最小生成樹', ['mst']],
  ['拓扑排序', 'Topological Sort', '拓撲排序'],
  ['强连通分量', 'Strongly Connected Components', '強連通分量', ['scc']],
  ['Tarjan 算法', 'Tarjan’s Algorithm', 'Tarjan 演算法', ['tarjan']],
  ['双连通分量', 'Biconnected Components', '雙連通分量'],
  ['割点', 'Articulation Points', '割點'],
  ['桥', 'Bridges', '橋'],
  ['二分图匹配', 'Bipartite Matching', '二分圖匹配'],
  ['图匹配', 'Graph Matching', '圖匹配', ['graph matchings', 'matchings']],
  ['网络流', 'Network Flow', '網路流', ['flows']],
  ['最大流', 'Maximum Flow'],
  ['最小割', 'Minimum Cut'],
  ['费用流', 'Minimum-Cost Flow', '費用流'],
  ['最近公共祖先', 'Lowest Common Ancestor', null, ['lca']],
  ['2-SAT', '2-SAT', null, ['2sat']],
  ['欧拉图', 'Eulerian Graphs', '歐拉圖'],
  ['欧拉路径', 'Eulerian Path', '歐拉路徑'],
  ['点分治', 'Centroid Decomposition', '點分治'],
  ['虚树', 'Virtual Tree', '虛樹'],

  ['数学基础', 'Math Fundamentals', '數學基礎'],
  ['数学', 'Math', '數學', ['mathematics']],
  ['数论', 'Number Theory', '數論'],
  ['最大公约数与扩展欧几里得', 'GCD and Extended Euclidean Algorithm', '最大公因數與擴展歐幾里得'],
  ['最大公约数', 'Greatest Common Divisor', '最大公因數', ['gcd']],
  ['扩展欧几里得', 'Extended Euclidean Algorithm', '擴展歐幾里得', ['extended euclid']],
  ['素数与筛法', 'Primes and Sieves', '質數與篩法'],
  ['素数', 'Primes', '質數'],
  ['素数筛法', 'Prime Sieve', '質數篩法', ['sieve']],
  ['模运算与逆元', 'Modular Arithmetic and Inverses', '模運算與逆元'],
  ['模运算', 'Modular Arithmetic', '模運算'],
  ['模逆元', 'Modular Inverse'],
  ['组合数学', 'Combinatorics', '組合數學'],
  ['概率与期望', 'Probability and Expectation', '機率與期望'],
  ['概率', 'Probability', '機率', ['probabilities']],
  ['博弈论', 'Game Theory', '博弈論', ['games']],
  ['线性代数', 'Linear Algebra', '線性代數'],
  ['高斯消元', 'Gaussian Elimination'],
  ['矩阵与快速幂', 'Matrices and Binary Exponentiation', '矩陣與快速冪'],
  ['矩阵', 'Matrices', '矩陣'],
  ['矩阵快速幂', 'Matrix Exponentiation', '矩陣快速冪'],
  ['多项式与 FFT/NTT', 'Polynomials and FFT/NTT', '多項式與 FFT/NTT'],
  ['多项式', 'Polynomials', '多項式'],
  ['快速傅里叶变换', 'Fast Fourier Transform', '快速傅立葉轉換', ['fft']],
  ['数论变换', 'Number-Theoretic Transform', '數論轉換', ['ntt']],
  ['莫比乌斯反演', 'Möbius Inversion', '莫比烏斯反演', ['mobius inversion']],
  ['中国剩余定理', 'Chinese Remainder Theorem', '中國剩餘定理', ['crt']],
  ['数值计算', 'Numerical Methods', '數值計算'],
  ['积分与数值积分', 'Integration and Numerical Integration', '積分與數值積分'],
  ['积分', 'Integration', '積分'],

  ['字符串基础', 'String Fundamentals', '字串基礎'],
  ['字符串', 'Strings', '字串', ['string']],
  ['字符串哈希', 'String Hashing', '字串雜湊'],
  ['哈希', 'Hashing', '雜湊'],
  ['KMP', 'KMP'],
  ['前缀函数', 'Prefix Function', '前綴函數'],
  ['Z 函数', 'Z Function', 'Z 函數', ['z-function', 'extended kmp']],
  ['字典树', 'Trie', '字典樹'],
  ['AC 自动机', 'Aho–Corasick Automaton', 'AC 自動機', ['aho-corasick', 'ac automaton']],
  ['后缀数组', 'Suffix Array', '後綴陣列', ['sa']],
  ['后缀自动机', 'Suffix Automaton', '後綴自動機', ['sam']],
  ['字符串后缀结构', 'String Suffix Structures', '字串後綴結構'],
  ['回文算法', 'Palindrome Algorithms', '迴文演算法', ['palindromes']],
  ['Manacher 算法', 'Manacher’s Algorithm', 'Manacher 演算法', ['manacher']],
  ['回文树', 'Palindromic Tree', '迴文樹'],
  ['Lyndon 分解', 'Lyndon Factorization'],

  ['计算几何基础', 'Computational Geometry Fundamentals', '計算幾何基礎'],
  ['计算几何', 'Computational Geometry', '計算幾何'],
  ['几何', 'Geometry', '幾何'],
  ['向量与点线位置关系', 'Vectors and Point-Line Relations', '向量與點線位置關係'],
  ['向量', 'Vectors'],
  ['凸包', 'Convex Hull'],
  ['扫描线与几何交', 'Sweep Line and Geometric Intersections', '掃描線與幾何交'],
  ['扫描线', 'Sweep Line', '掃描線'],
  ['半平面交', 'Half-Plane Intersection', null, ['half plane intersection']],
  ['圆与球', 'Circles and Spheres', '圓與球'],
  ['圆', 'Circles', '圓'],
  ['旋转卡壳', 'Rotating Calipers', '旋轉卡尺'],
  ['平面最近点对', 'Closest Pair of Points', '平面最近點對', ['closest pair']],

  ['表达式解析', 'Expression Parsing', '運算式剖析'],
  ['交互题', 'Interactive', '互動題'],
  ['调度', 'Scheduling', '排程', ['schedules']],
  ['特殊题', 'Special', '特殊題', ['*special']],
];

function normalize(value) {
  return typeof value === 'string' ? value.trim().toLowerCase().replace(/\s+/g, ' ') : '';
}

const labelsByName = new Map();
for (const [zh, en, traditional, aliases = []] of translations) {
  const tw = traditional || zh;
  const names = [zh, en, tw, ...aliases].map(normalize);
  const entry = { zh, en, tw, names };
  // A shared display label keeps its first mapping. Each English name still has its own entry.
  for (const name of names) {
    if (!labelsByName.has(name)) labelsByName.set(name, entry);
  }
}

export function algorithmTagLabel(name, locale) {
  const entry = labelsByName.get(normalize(name));
  const language = normalize(locale);
  if (!entry) return name;
  if (language === 'zh-tw') return entry.tw;
  if (language.startsWith('zh')) return entry.zh;
  return language.startsWith('en') ? entry.en : name;
}

export function matchesAlgorithmTag(name, query) {
  const key = normalize(name);
  const search = normalize(query);
  const entry = labelsByName.get(key);
  return entry ? entry.names.some(label => label.includes(search)) : key.includes(search);
}
