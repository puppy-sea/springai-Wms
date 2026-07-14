#!/usr/bin/env python3
"""
WMS-AI 防超卖压测脚本
场景: 200 个订单并发预占同一 SKU(库存=100, 每单扣 1) → 应 100 成功 + 100 STOCK_INSUFFICIENT, 0 超卖
用法: python3 loadtest.py
前置: admin 已启动 + security.excludes 含 /wms/reservation/**
"""
import json, threading, time, pymysql, redis, urllib.request

DB = dict(host='127.0.0.1', port=13306, user='root', password='password', database='monitor-admin')
REDIS = dict(host='127.0.0.1', port=6379, password='password')
BASE = 'http://127.0.0.1:8080'
SKU_ID = 1
STOCK = 100
N_ORDERS = 200

results = []
lock = threading.Lock()

def seed():
    """Seed: Redis 库存=100 + DB 200 个出库单(各 1 行 qty=1)"""
    rd = redis.Redis(**REDIS, decode_responses=True)
    rd.set(f'stock:sku:{SKU_ID}', STOCK)
    rd.delete(*rd.keys('reservation:*')) if rd.keys('reservation:*') else None
    rd.delete(*rd.keys('idem:*')) if rd.keys('idem:*') else None
    print(f'[seed] Redis stock:sku:{SKU_ID} = {STOCK}')

    conn = pymysql.connect(**DB)
    cur = conn.cursor()
    cur.execute("DELETE FROM wms_stock_reservation WHERE idempotent_key LIKE 'LOADTEST-%'")
    cur.execute("DELETE FROM wms_inventory_flow WHERE biz_no LIKE 'LOADTEST-%'")
    cur.execute("DELETE FROM wms_idempotent_log WHERE idempotent_key LIKE 'LOADTEST-%'")
    cur.execute("DELETE FROM wms_outbound_order_item WHERE order_no LIKE 'LOADTEST-%'")
    cur.execute("DELETE FROM wms_outbound_order WHERE order_no LIKE 'LOADTEST-%'")
    conn.commit()

    order_ids = []
    BASE_ID = 9000000000001  # 避免与雪花ID冲突
    for i in range(N_ORDERS):
        order_no = f'LOADTEST-O{i}'
        oid = BASE_ID + i
        cur.execute(
            "INSERT INTO wms_outbound_order (id,order_no,biz_no,order_type,warehouse_id,owner_id,order_status,total_item_count,total_qty,pre_occupy_success,create_time,update_time,deleted) "
            f"VALUES ({oid},'{order_no}','{order_no}','SALE',1,1,0,1,1,0,NOW(),NOW(),0)")
        cur.execute(
            "INSERT INTO wms_outbound_order_item (id,order_id,order_no,line_no,product_id,sku_id,goods_status,request_qty,item_status,create_time,update_time,deleted) "
            f"VALUES ({BASE_ID + 100000 + i},{oid},'{order_no}',1,1,{SKU_ID},'GOOD',1,0,NOW(),NOW(),0)")
        item_id = BASE_ID + 100000 + i
        order_ids.append((oid, order_no, item_id))
    conn.commit()
    cur.close(); conn.close()
    print(f'[seed] DB {N_ORDERS} orders created')
    return order_ids

def reserve(order_id, order_no, item_id, idx):
    """单个预占请求"""
    body = json.dumps({
        'orderId': order_id,
        'orderNo': order_no,
        'warehouseId': 1,
        'ownerId': 1,
        'businessNo': f'LOADTEST-B{idx}',
        'expireSeconds': 1800,
        'lines': [{'orderItemId': item_id, 'productId': 1, 'skuId': SKU_ID, 'goodsStatus': 'GOOD', 'qty': 1}],
    })
    req = urllib.request.Request(f'{BASE}/wms/reservation/reserve', data=body.encode(), headers={'Content-Type': 'application/json'})
    try:
        resp = urllib.request.urlopen(req, timeout=30)
        data = json.loads(resp.read().decode())
        with lock:
            results.append(data.get('code'))
    except urllib.error.HTTPError as e:
        data = json.loads(e.read().decode())
        with lock:
            results.append(data.get('code'))
    except Exception as e:
        with lock:
            results.append(f'ERR:{e}')

def verify():
    """压测后验证: 0 超卖"""
    rd = redis.Redis(**REDIS, decode_responses=True)
    redis_avail = int(rd.get(f'stock:sku:{SKU_ID}') or 0)

    conn = pymysql.connect(**DB)
    cur = conn.cursor()
    cur.execute("SELECT reservation_status, COUNT(*) FROM wms_stock_reservation WHERE idempotent_key LIKE 'LOADTEST-%' GROUP BY reservation_status")
    res_counts = cur.fetchall()
    cur.execute("SELECT COUNT(*) FROM wms_inventory_flow WHERE biz_no LIKE 'LOADTEST-%'")
    flow_count = cur.fetchone()[0]
    cur.execute("SELECT order_status, COUNT(*) FROM wms_outbound_order WHERE order_no LIKE 'LOADTEST-%' GROUP BY order_status")
    order_counts = cur.fetchall()
    cur.close(); conn.close()

    print('\n' + '='*60)
    print('  防超卖压测结果')
    print('='*60)

    # HTTP 响应码统计
    success = results.count(200)
    insufficient = results.count(40001)
    other = len(results) - success - insufficient
    print(f'\n[HTTP 响应]')
    print(f'  成功(200):     {success}')
    print(f'  库存不足(40001): {insufficient}')
    print(f'  其他:          {other}')
    print(f'  总计:          {len(results)}')

    print(f'\n[Redis]')
    print(f'  stock:sku:{SKU_ID} = {redis_avail}')
    print(f'  期望 = {STOCK - success} (初始{STOCK} - 成功{success})')
    print(f'  {"✅ 不超卖" if redis_avail == STOCK - success else "❌ 超卖/不一致"}')

    print(f'\n[DB 预占记录]')
    for status, cnt in res_counts:
        print(f'  status={status}: {cnt} 条')

    print(f'\n[DB 出库单]')
    for status, cnt in order_counts:
        print(f'  order_status={status}: {cnt} 条')

    print(f'\n[库存流水]')
    print(f'  flow 记录数: {flow_count}')
    print(f'  期望 = {success} (每成功预占 1 条)')

    # 最终判定
    print(f'\n{"="*60}')
    if redis_avail >= 0 and redis_avail == STOCK - success and success <= STOCK:
        print(f'  ✅ 防超卖验证通过: {success} 单成功, Redis={redis_avail}, 无超卖')
    else:
        print(f'  ❌ 防超卖验证失败: Redis={redis_avail}, 期望={STOCK - success}')
    print(f'{"="*60}')

def main():
    import sys, os
    csv_path = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'order_ids.csv')

    if '--seed-only' in sys.argv:
        print('[seed-only] Seeding + exporting CSV...')
        try:
            order_ids = seed()
        except Exception as e:
            print(f'[seed-only] SEED FAILED: {e}')
            import traceback; traceback.print_exc()
            return
        with open(csv_path, 'w') as f:
            f.write('orderId,orderNo,itemId\n')
            for oid, ono, iid in order_ids:
                f.write(f'{oid},{ono},{iid}\n')
        print(f'[seed-only] CSV exported: {csv_path} ({len(order_ids)} rows)')
        print('[seed-only] Now open JMeter .jmx and run.')
        return

    print('[1/4] Seeding...')
    order_ids = seed()

    print(f'[2/4] Firing {N_ORDERS} concurrent reserve requests...')
    threads = []
    t0 = time.time()
    for idx, (oid, ono, iid) in enumerate(order_ids):
        t = threading.Thread(target=reserve, args=(oid, ono, iid, idx))
        threads.append(t)
        t.start()
    for t in threads:
        t.join()
    elapsed = time.time() - t0
    print(f'  完成: {N_ORDERS} 请求, 耗时 {elapsed:.2f}s, QPS={N_ORDERS/elapsed:.1f}')

    print('[3/4] Verifying...')
    verify()

    print('[4/4] Done.')

if __name__ == '__main__':
    main()
