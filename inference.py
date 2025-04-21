# Install required packages.
import argparse
import os
import sys
import time
import dgl
import dgl.graphbolt as gb  # DGL GraphBolt，专门处理大规模图数据的库
import numpy as np
import sklearn.metrics
import torch
import torch.nn.functional as F
from tqdm.auto import tqdm
from dgl.graphbolt.impl import OnDiskFeatureDataDomain

# 将父目录添加到 sys.path 中
sys.path.append(os.path.abspath(os.path.join(os.path.dirname(__file__), '..')))

# 然后可以正常导入 mylog 模块
from mylog import get_logger

mlog = get_logger()

# 从模型文件中导入SAGE模型
from model.model import SAGE, GCN


def get_true_size(obj):
    if isinstance(obj, torch.Tensor):
        return obj.element_size() * obj.nelement()  # 张量真实占用
    elif isinstance(obj, (list, tuple, dict)):
        return sum(get_true_size(x) for x in (obj if not isinstance(obj, dict) else obj.values()))
    elif hasattr(obj, '__dict__'):
        return get_true_size(obj.__dict__)
    else:
        return sys.getsizeof(obj)  # 其他Python对象


# 创建邻居采样数据加载器，用于将图数据转换为小批次数据
def create_sample_neighbor_dataloader(itemset, shuffle, args):
    datapipe = gb.ItemSampler(itemset, batch_size=args.batch_size, shuffle=shuffle, seed=97)
    datapipe = datapipe.copy_to(args.device, non_blocking=True)
    datapipe = datapipe.sample_neighbor(graph, args.fanouts)
    datapipe = datapipe.fetch_feature(feature, node_feature_keys=["feat"])
    return gb.DataLoader(datapipe)


def create_sample_neighbor_dataloader2(itemset, shuffle, args):
    datapipe = gb.ItemSampler(itemset, batch_size=args.batch_size, shuffle=shuffle, seed=97)
    datapipe = datapipe.copy_to(args.device, non_blocking=True)
    datapipe = gb.NeighborSampler(datapipe, graph, args.fanouts, replace=False, prob_name=None, deduplicate=True,
                                  overlap_fetch=False, num_gpu_cached_edges=0, gpu_cache_threshold=1,
                                  asynchronous=False)

    datapipe = datapipe.fetch_feature(feature, node_feature_keys=["feat"])
    return gb.DataLoader(datapipe)


# 训练和验证过程的函数
def inference(args,cached_feature):
    model.load_state_dict(torch.load(args.model_path, weights_only=True))  # 安全地加载模型参数

    # 开始推理
    mlog("开始推理")
    tis = time.time()
    # test_dataloader = create_sample_neighbor_dataloader(test_set, shuffle=False, args=args)
    test_dataloader = create_sample_neighbor_dataloader(test_set, shuffle=False, args=args)

    predictions = []  # 存储所有预测结果
    labels = []  # 存储所有真实标签
    a = 1
    with tqdm(test_dataloader) as tq, torch.no_grad():  # 不需要计算梯度
        for data in tq:  # 遍历验证数据
            if a == 1:
                # print("="*40)
                # mlog(data)
                # mlog(data.blocks)
                # mlog(type(data.blocks))
                # print("="*40)
                a = 0
            x = data.node_features["feat"]  # 获取节点特征
            labels.append(data.labels.cpu().numpy())  # 存储真实标签
            predictions.append(model(data.blocks, x).argmax(1).cpu().numpy())  # 存储预测结果
        predictions = np.concatenate(predictions)  # 合并所有预测结果
        labels = np.concatenate(labels)  # 合并所有真实标签
        accuracy = sklearn.metrics.accuracy_score(labels, predictions)  # 计算准确率
        mlog(f"accuracy: {accuracy * 100:.2f}%")

    mlog(f"Inference total time: {time.time() - tis:.3f} s")


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    # 数据集参数
    parser.add_argument("--dataset", type=str,
                        # choices=['ogbn-papers100M', 'ogbn-products', 'reddit', 'ogbn-arxiv'],
                        default='ogbn-products')
    parser.add_argument("--model", type=str, default="SAGE")
    parser.add_argument("--kaiguan", type=int, default=0)  # debug全局开关

    # 运行参数
    parser.add_argument("--batch_size", type=int, default=5000)  # 批次大小
    parser.add_argument("--pre_batches", type=int, default=5)  # 预处理节点数
    parser.add_argument("--fanouts", type=str, default='15,10,5')  # 每层的邻居采样数量
    parser.add_argument("--device", type=str, default='cuda')  # 设备
    parser.add_argument('--model-path', type=str, required=True, help='Path to the saved model')  # 保存的模型路径

    # GNN模型参数
    parser.add_argument('--hidden', type=int, default=128)  # 隐藏层单元数
    parser.add_argument('--dropout', type=float, default=0.5)  # Dropout比率
    parser.add_argument('--lr', type=float, default=0.003)  # 学习率
    args = parser.parse_args()
    mlog(args)

    # 开始计时
    start_time = time.time()

    # 加载数据集
    start = time.time()
    dataset = gb.BuiltinDataset(args.dataset, root='../datasets').load()
    mlog(f"数据集加载时间{time.time() - start}")
    mlog(dataset)

    # 加载数据集部分
    graph = dataset.graph.pin_memory_()
    feature = dataset.feature.pin_memory_()
    mlog(f"feature的类型:{type(feature)}")

    # 2. 初始化GPU缓存
    print(feature.keys())
    key = (OnDiskFeatureDataDomain.NODE, None, "feat")
    # 获取张量
    tensor_feature = feature.read(OnDiskFeatureDataDomain.NODE, None, "feat")
    print("狗" * 70)
    cached_feature = gb.TorchBasedFeature(tensor_feature, 100)

    print("狗" * 70)

    # graph = dataset.graph.to(args.device)
    # feature = dataset.feature.to(args.device)
    # graph = dataset.graph
    # feature = dataset.feature

    test_set = dataset.tasks[0].test_set
    task_name = dataset.tasks[0].metadata["name"]
    num_classes = dataset.tasks[0].metadata["num_classes"]

    args.fanouts = [int(x) for x in args.fanouts.split(",")]
    # args.batch_size *= 10
    # data = next(iter(create_sample_neighbor_dataloader(test_set, shuffle=False, args=args)))
    # data = next(iter(create_sample_neighbor_dataloader(test_set, shuffle=False, args=args)))
    # print("=" * 120)
    # print(data)
    # print(type(data))
    # size = sys.getsizeof(data)
    # print(f"True size: {get_true_size(data) / (1024 ** 2):.2f} MB")
    # for i, subgraph in enumerate(data.sampled_subgraphs):
    #     num_nodes = len(torch.unique(subgraph.original_row_node_ids))
    #     print(f"Number of unique nodes in Layer {i + 1}: {num_nodes}")
    # print(data.seeds.shape)
    # print("=" * 120)
    # mfgs = data.blocks
    # input_nodes = mfgs[0].srcdata[dgl.NID]

    in_size = feature.size("node", None, "feat")[0]
    if args.model == "GCN":
        model = GCN(in_size, args.hidden, num_classes, len(args.fanouts), F.relu, args.dropout).to(args.device)
    elif args.model == "SAGE":
        model = SAGE(in_size, args.hidden, num_classes, len(args.fanouts), F.relu, args.dropout).to(args.device)

    # opt = torch.optim.Adam(model.parameters())

    # adj_counts, nfeat_counts = generate_stats_inference_test(args,graph,train_set)
    inference(args, cached_feature)
