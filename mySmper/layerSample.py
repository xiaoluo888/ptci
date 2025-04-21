from torch.utils.data import functional_datapipe
from dgl.graphbolt import SubgraphSampler


@functional_datapipe("layer_wise_sampler")
class LayerWiseSampler(SubgraphSampler):
    def __init__(self, datapipe, graph, fanouts):
        super().__init__(datapipe)
        self.graph = graph
        self.fanouts = fanouts

    def sample_subgraphs(self, seeds):
        # 从给定的种子节点开始，逐层采样子图
        subgraphs = []
        subgraphs_nodes = []
        current_seeds = seeds
        for fanout in reversed(self.fanouts):
            sampled_nodes = []
            subgraph = []
            for node in current_seeds:
                neighbors = self.graph.sample_neighbors(node, fanout)
                sampled_nodes.extend(neighbors)
                subgraph.append((node, neighbors))
            subgraphs.insert(0, subgraph)
            subgraphs_nodes.extend(sampled_nodes)
            current_seeds = sampled_nodes  # 更新种子节点为这一层采样的节点

        subgraphs_nodes = torch.unique(torch.tensor(subgraphs_nodes))
        return subgraphs_nodes, subgraphs

    def forward(self, datapipe):
        # 应用采样逻辑到整个数据管道
        return datapipe.map(self.sample_subgraphs)
