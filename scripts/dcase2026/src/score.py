from sklearn.metrics import roc_auc_score


def metrics(y, source, s):
    return [roc_auc_score(y[m], s[m]) for m in (source | y, ~source | y)] + [
        roc_auc_score(y, s, max_fpr=0.1)
    ]
