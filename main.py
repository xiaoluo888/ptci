# Install required packages.
import os
import argparse
import time
import sys
import torch
import numpy as np
import torch.nn.functional as F
import sklearn.metrics
from torch.multiprocessing import set_sharing_strategy  # 用于多进程共享内存
from pympler import asizeof
from tqdm.auto import tqdm
import dgl
import dgl.graphbolt as gb  # DGL GraphBolt，专门处理大规模图数据的库
from torch.xpu import device  # 可能用于特定硬件加速（如AI加速器）
sys.path.append(os.path.abspath(os.path.join(os.path.dirname(__file__), '..')))
from mylog import get_logger
mlog = get_logger()
# 从模型文件中导入SAGE模型
from model.model import SAGE, GCN
# 仅在确保Python解释器识别包结构时使用
from common.amazon2boltgraph import CustomDataLoader


# 创建数据加载器，用于将图数据转换为小批次数据
def create_dataloader(itemset, shuffle, args):
    datapipe = gb.ItemSampler(itemset, batch_size=args.batch_size, shuffle=shuffle)
    # datapipe = gb.NeighborSampler(itemset, batch_size=args.batch_size, shuffle=shuffle)
    datapipe = datapipe.copy_to(args.device)
    datapipe = datapipe.sample_neighbor(graph, args.fanouts)
    datapipe = datapipe.fetch_feature(feature, node_feature_keys=["feat"])
    return gb.DataLoader(datapipe)


# 训练和验证过程的函数
def entry(args):
    # 早停相关参数定义
    patience = 10  # 如果验证准确度连续若干次没有提升，就停止训练
    best_acc = 0  # 初始时的最佳准确度
    counter = 0  # 计数器，用于记录没有提升的epoch次数
    stop_epoch = 0  # 用于记录触发早停时的epoch编号

    # 迭代训练指定的epoch数
    for epoch in range(args.epochs):
        model.train()
        with tqdm(train_dataloader) as tq:  # 使用进度条来显示训练进度
            for step, data in enumerate(tq):  # 遍历训练数据
                x = data.node_features["feat"]  # 获取节点特征
                labels = data.labels  # 获取节点标签
                predictions = model(data.blocks, x)  # 使用模型进行预测
                loss = F.cross_entropy(predictions, labels)  # 计算交叉熵损失
                opt.zero_grad()  # 清除梯度
                loss.backward()  # 反向传播计算梯度
                opt.step()  # 更新参数
                accuracy = sklearn.metrics.accuracy_score(  # 计算准确度
                    labels.cpu().numpy(),
                    predictions.argmax(1).detach().cpu().numpy(),
                )
                tq.set_postfix(  # 更新进度条上的信息（损失和准确度）
                    {"loss": "%.03f" % loss.item(), "acc": "%.03f" % accuracy},
                    refresh=False,
                )

        model.eval()

        predictions = []  # 存储所有预测结果
        labels = []  # 存储所有真实标签
        with tqdm(valid_dataloader) as tq, torch.no_grad():  # 不需要计算梯度
            for data in tq:  # 遍历验证数据
                x = data.node_features["feat"]  # 获取节点特征
                labels.append(data.labels.cpu().numpy())  # 存储真实标签
                predictions.append(model(data.blocks, x).argmax(1).cpu().numpy())  # 存储预测结果
            predictions = np.concatenate(predictions)  # 合并所有预测结果
            labels = np.concatenate(labels)  # 合并所有真实标签
            accuracy = sklearn.metrics.accuracy_score(labels, predictions)  # 计算准确率
            print("Epoch {} Validation Accuracy {}".format(epoch, accuracy))

            # 早停
        if accuracy > best_acc:
            best_acc = accuracy
            counter = 0
            torch.save(model.state_dict(), args.dataset + '_' + args.model + '_best_model.pth')  # 保存最佳模型
            stop_epoch = epoch
        else:
            counter += 1
        if counter > patience:
            mlog(f"Early stopping triggered at {stop_epoch}th epoch. best_acc:{best_acc * 100:.3f}%")
            break
        #  ogbn-products_SAGE_best_model.pth


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    # 数据集参数
    parser.add_argument("--dataset", type=str,
                        # choices=['ogbn-papers100M', 'ogbn-products', 'reddit', 'ogbn-arxiv', 'yelp', 'amazon','igb-hom-medium','igb-hom-tiny'],
                        default='ogbn-products')
    parser.add_argument("--model", type=str, default="SAGE")
    parser.add_argument("--kaiguan", type=int, default=0)  # debug全局开关

    # 运行参数
    parser.add_argument("--batch_size", type=int, default=5000)  # 批次大小
    parser.add_argument("--epochs", type=int, default=1000)  # 训练批次数
    parser.add_argument("--fanouts", type=str, default='4,4,4')  # 每层的邻居采样数量
    parser.add_argument("--device", type=str, default='cuda')  # 设备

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
    if args.dataset in {'yelp', 'amazon'}:
        # loader = CustomDataLoader(args.dataset, root_dir='/home/luoyi/mycode/myGraph/preprocess')
        loader = CustomDataLoader(args.dataset, root_dir="/home/luoyi/mycode/myGraph/preprocess", device="cuda:0")
        dataset = loader.load()
    else:
        dataset = gb.BuiltinDataset(args.dataset, root='../datasets').load()
    end = time.time()
    mlog(f"数据集加载时间{end - start}")
    graph = dataset.graph.to(args.device)

    mlog(type(dataset.feature))
    feature = dataset.feature.to(args.device)

    train_set = dataset.tasks[0].train_set
    valid_set = dataset.tasks[0].validation_set
    test_set = dataset.tasks[0].test_set
    task_name = dataset.tasks[0].metadata["name"]
    num_classes = dataset.tasks[0].metadata["num_classes"]

    args.fanouts = [int(x) for x in args.fanouts.split(",")]
    data = next(iter(create_dataloader(train_set, shuffle=True, args=args)))
    print("="*200)
    mlog(type(graph))
    print("Estimated size (pympler.asizeof):",  asizeof.asizeof(graph),  "bytes")
    print("="*200)

    mfgs = data.blocks
    input_nodes = mfgs[0].srcdata[dgl.NID]

    in_size = feature.size("node", None, "feat")[0]
    if args.model == "GCN":
        model = GCN(in_size, args.hidden, num_classes, len(args.fanouts), F.relu, args.dropout).to(args.device)
    elif args.model == "SAGE":
        model = SAGE(in_size, args.hidden, num_classes, len(args.fanouts), F.relu, args.dropout).to(args.device)

    opt = torch.optim.Adam(model.parameters())

    train_dataloader = create_dataloader(train_set, shuffle=True, args=args)
    valid_dataloader = create_dataloader(valid_set, shuffle=False, args=args)
    #
    entry(args)
    end_time = time.time()
    mlog(f"total time: {end_time - start_time:.3f} s")

    # model.load_state_dict(torch.load("ogbn-products_best_model.pth", weights_only=True))  # 加载模型参数

    # 开始推理

    mlog("开始推理")
    tis = time.time()
    test_dataloader = create_dataloader(test_set, shuffle=False, args=args)

    predictions = []  # 存储所有预测结果
    labels = []  # 存储所有真实标签
    with tqdm(test_dataloader) as tq, torch.no_grad():  # 不需要计算梯度
        for data in tq:  # 遍历验证数据
            x = data.node_features["feat"]  # 获取节点特征
            labels.append(data.labels.cpu().numpy())  # 存储真实标签
            predictions.append(model(data.blocks, x).argmax(1).cpu().numpy())  # 存储预测结果
        predictions = np.concatenate(predictions)  # 合并所有预测结果
        labels = np.concatenate(labels)  # 合并所有真实标签
        accuracy = sklearn.metrics.accuracy_score(labels, predictions)  # 计算准确率
        print("Accuracy {}".format(accuracy))

    mlog(f"Inference total time: {time.time() - tis:.3f} s")
