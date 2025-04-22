# Install required packages.
import argparse
import os
import sys
import time
import dgl
import dgl.graphbolt as gb  # DGL GraphBolt，专门处理大规模图数据的库
import torch
import torch.nn.functional as F
import torchmetrics.functional as MF
import tqdm
from dgl.graphbolt.impl import OnDiskFeatureDataDomain

# 将父目录添加到 sys.path 中
sys.path.append(os.path.abspath(os.path.join(os.path.dirname(__file__), '..')))

# 然后可以正常导入 mylog 模块
from mylog import get_logger

mlog = get_logger()

# 从模型文件中导入SAGE模型
from model.model import SAGE, GCN


# 创建邻居采样数据加载器，用于将图数据转换为小批次数据
def create_sample_neighbor_dataloader(itemset, shuffle, args):
    datapipe = gb.ItemSampler(itemset, batch_size=args.batch_size, shuffle=shuffle, seed=97)
    datapipe = datapipe.copy_to(args.device, non_blocking=True)
    datapipe = datapipe.sample_neighbor(graph, args.fanout)
    datapipe = datapipe.fetch_feature(feature, node_feature_keys=["feat"])
    return gb.DataLoader(datapipe)


def create_dataloader(args, graph, features, itemset, device, is_train):
    datapipe = gb.ItemSampler(itemset, batch_size=args.batch_size,shuffle=is_train,seed=97)
    if args.storage_device != "cpu":
        datapipe = datapipe.copy_to(device)
    datapipe = datapipe.sample_neighbor(
        graph,
        args.fanout,
        overlap_fetch=args.storage_device == "pinned",
        asynchronous=args.storage_device != "cpu",
    )
    datapipe = datapipe.fetch_feature(features, node_feature_keys=["feat"])
    if args.storage_device == "cpu":
        datapipe = datapipe.copy_to(device)
    dataloader = gb.DataLoader(datapipe)
    return dataloader


@torch.no_grad()
def evaluate(model, dataloader, num_classes, device):
    model.eval()  # 设置模型为评估模式
    y = []
    y_hats = []
    # 直接遍历 dataloader，单GPU情况下不需要用 rank 判断
    for data in tqdm.tqdm(dataloader):
        x = data.node_features["feat"]
        y.append(data.labels)
        y_hats.append(model(data.blocks, x))  # 单GPU下直接调用模型

    # 计算准确率
    res = MF.accuracy(
        torch.cat(y_hats),
        torch.cat(y),
        task="multiclass",
        num_classes=num_classes,
    )

    return res.to(device), sum(y_i.size(0) for y_i in y)  # 返回准确率和样本总数


# 训练和验证过程的函数
def inference(args):
    model.load_state_dict(torch.load(args.model_path, weights_only=True))  # 安全地加载模型参数   cuda:0

    # 开始推理
    mlog("开始推理")
    # device = next(model.parameters()).device
    # print(device)
    tis = time.time()
    # test_dataloader = create_sample_neighbor_dataloader(test_set, shuffle=False, args=args)
    test_dataloader = create_dataloader(args, graph, feature, test_set, args.device, is_train=False)
    test_acc, num_test_items = evaluate(model, test_dataloader, num_classes, args.device)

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
    parser.add_argument("--fanout", type=str, default='15,10,5')  # 每层的邻居采样数量
    parser.add_argument("--gpu-cache-size", type=int, default= 1024 * 1024 * 1024,
                        help="The capacity of the GPU cache in bytes.")
    parser.add_argument("--mode",
                        default="pinned-cuda", choices=["cuda-cuda", "pinned-cuda", "cuda-cuda"])
    parser.add_argument('--model-path', type=str, required=True, help='Path to the saved model')  # 保存的模型路径

    # GNN模型参数
    parser.add_argument('--hidden', type=int, default=128)  # 隐藏层单元数
    parser.add_argument('--dropout', type=float, default=0.5)  # Dropout比率
    parser.add_argument('--lr', type=float, default=0.003)  # 学习率
    args = parser.parse_args()
    mlog(args)

    args.storage_device, args.device = args.mode.split("-")
    # 开始计时
    start_time = time.time()

    # 加载数据集
    start = time.time()
    dataset = gb.BuiltinDataset(args.dataset, root='../datasets').load()
    mlog(f"数据集加载时间{time.time() - start}")
    mlog(dataset)

    # 加载数据集部分
    if args.storage_device == "pinned":
        graph = dataset.graph.pin_memory_()
        feature = dataset.feature.pin_memory_()
    else:
        graph = dataset.graph.to(args.storage_device)
        feature = dataset.feature.to(args.storage_device)

    test_set = dataset.tasks[0].test_set
    task_name = dataset.tasks[0].metadata["name"]
    num_classes = dataset.tasks[0].metadata["num_classes"]
    args.fanout = [int(x) for x in args.fanout.split(",")]

    if args.gpu_cache_size > 0 and args.storage_device != "cuda":
        feature[("node", None, "feat")] = gb.gpu_cached_feature(
            feature[("node", None, "feat")],
            args.gpu_cache_size,
        )
    in_size = feature.size("node", None, "feat")[0]
    if args.model == "GCN":
        model = GCN(in_size, args.hidden, num_classes, len(args.fanout), F.relu, args.dropout).to(args.device)
    elif args.model == "SAGE":
        model = SAGE(in_size, args.hidden, num_classes, len(args.fanout), F.relu, args.dropout).to(args.device)
    inference(args)