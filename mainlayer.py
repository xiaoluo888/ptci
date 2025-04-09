# 导入必要的库
import os
import torch
import numpy as np
from tqdm.auto import tqdm
import dgl
import dgl.graphbolt as gb  # DGL GraphBolt，专门处理大规模图数据的库
from torch.xpu import device  # 可能用于特定硬件加速（如AI加速器）
from model.model import SAGE, GCN
import torch.nn.functional as F
import sklearn.metrics
import argparse
import time
# 加载自定义模型
def load_model(args):
    """加载预训练模型"""
    in_size = feature.size("node", None, "feat")[0]
    if args.model == "GCN":
        model = GCN(in_size, args.hidden, num_classes, len(args.layers), F.relu, args.dropout).to(args.device)
    elif args.model == "SAGE":
        model = SAGE(in_size, args.hidden, num_classes, len(args.layers), F.relu, args.dropout).to(args.device)

        # 加载模型权重
    model_path = f"{args.dataset}_{args.model}_best_model.pth"
    if os.path.exists(model_path):
        model.load_state_dict(torch.load(model_path))
        print(f"Model loaded from {model_path}")
    else:
        raise FileNotFoundError(f"Model file not found: {model_path}")
    return model


# 创建分层采样的数据加载器
def create_layerwise_dataloader(itemset, graph, feature, args):
    """创建分层采样的数据加载器"""
    datapipe = gb.ItemSampler(itemset, batch_size=args.batch_size, shuffle=False)
    datapipe = datapipe.copy_to(args.device)
    return gb.DataLoader(datapipe)


# 分层采样推理函数
def layerwise_inference(args, model, test_set, graph, feature):
    """分层采样推理主函数"""
    model.eval()  # 切换到推理模式
    predictions = []  # 存储所有预测结果
    labels = []  # 存储所有真实标签

    # 创建测试集的数据加载器
    test_dataloader = create_layerwise_dataloader(test_set, graph, feature, args)

    with tqdm(test_dataloader) as tq, torch.no_grad():  # 不需要计算梯度
        for data in tq:  # 遍历测试数据
            x = data.node_features["feat"]  # 获取节点特征
            labels.append(data.labels.cpu().numpy())  # 存储真实标签

            # 逐层计算
            blocks = [graph] * len(args.layers)  # 假设每一层都使用完整的图
            predictions.append(model(blocks, x).argmax(1).cpu().numpy())  # 存储预测结果

    # 合并所有预测结果和真实标签
    predictions = np.concatenate(predictions)
    labels = np.concatenate(labels)
    accuracy = sklearn.metrics.accuracy_score(labels, predictions)  # 计算准确率
    print(f"Layer-wise Inference Accuracy: {accuracy * 100:.3f}%")


# 主函数入口
if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    # 数据集参数
    parser.add_argument("--dataset", type=str, default='ogbn-products')
    parser.add_argument("--model", type=str, default="SAGE")
    parser.add_argument("--batch_size", type=int, default=5000)  # 批次大小
    parser.add_argument("--device", type=str, default='cuda')  # 设备
    parser.add_argument("--layers", type=int, default=1)  # 模型层数
    args = parser.parse_args()

    # 加载数据集
    dataset = gb.BuiltinDataset(args.dataset, root='../datasets').load()
    graph = dataset.graph.to(args.device)
    feature = dataset.feature.to(args.device)
    test_set = dataset.tasks[0].test_set
    num_classes = dataset.tasks[0].metadata["num_classes"]

    # 加载模型
    model = load_model(args)

    # 开始分层采样推理
    print("开始分层采样推理...")
    start_time = time.time()
    layerwise_inference(args, model, test_set, graph, feature)
    end_time = time.time()
    print(f"Inference total time: {end_time - start_time:.3f} s")