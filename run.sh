export PYTORCH_CUDA_ALLOC_CONF=expandable_segments:True
#python pipe.py --batch_size 5000 --model 'GCN' --fanouts '15,10,5' --dataset igb-hom-medium
#python main.py --batch_size 1024 --model 'GCN' --fanouts '25,10,5' --dataset ogbn-products
#python main.py --batch_size 5000 --model 'GCN' --fanouts '15,10,5' --dataset amazon
#python main.py --batch_size 4096 --model 'SAGE' --fanouts '25,10,5' --dataset igb-hom-tiny


#python dci.py --batch_size 4096 --model 'SAGE' --fanouts '15,10,5' --dataset ogbn-products --model-path './layermodel/ogbn-products_SAGE_best_model.pth'
#python dci.py --batch_size 1024 --model 'SAGE' --fanouts '8,4,2' --dataset ogbn-products --model-path './layermodel/ogbn-products_SAGE_best_model.pth'
#python dci.py --batch_size 1024 --model 'SAGE' --fanouts '2,2,2' --dataset ogbn-products --model-path './layermodel/ogbn-products_SAGE_best_model.pth'
python inference.py --batch_size 4096 --model 'SAGE' --dataset ogbn-products-seeds --model-path './layermodel/ogbn-products_SAGE_best_model.pth'


#python nopipe.py --batch_size 10000 --model 'GCN'
#python ./preprocess/arxiv.py

