import base64
import html
import json
import os
import threading
import time
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

payments = {}
keys = {}
lock = threading.RLock()
settings = {'status': 200, 'delay': 0}


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def reply(self, status, body, content='application/json'):
        data = (json.dumps(body) if content == 'application/json' else body).encode()
        self.send_response(status)
        self.send_header('Content-Type', content + '; charset=utf-8')
        self.send_header('Content-Length', str(len(data)))
        self.end_headers()
        try:
            self.wfile.write(data)
        except BrokenPipeError:
            pass

    def read_body(self):
        size = int(self.headers.get('Content-Length', '0'))
        if size > 32768:
            raise ValueError('body too large')
        return json.loads(self.rfile.read(size) or b'{}')

    def authorized(self):
        credentials = os.environ.get('MOCK_SHOP_ID', 'mock-shop') + ':' + os.environ.get('MOCK_SECRET_KEY', 'test_mock')
        return self.headers.get('Authorization') == 'Basic ' + base64.b64encode(credentials.encode()).decode()

    def before_api(self):
        if not self.authorized():
            self.reply(401, {'type': 'error', 'code': 'invalid_credentials'})
            return False
        time.sleep(settings['delay'])
        if settings['status'] != 200:
            self.reply(settings['status'], {'type': 'error', 'code': 'mock_failure'})
            return False
        return True

    def do_GET(self):
        path = urlsplit(self.path).path
        if path == '/health':
            return self.reply(200, {'status': 'ok'})
        if path == '/__admin/stats':
            return self.reply(200, {'payments': len(payments), 'keys': len(keys)})
        if path.startswith('/checkout/'):
            return self.checkout(path.rsplit('/', 1)[-1])
        if path.startswith('/v3/payments/') and self.before_api():
            with lock:
                payment = payments.get(path.rsplit('/', 1)[-1])
                return self.reply(200 if payment else 404, payment or {'code': 'not_found'})
        if not path.startswith('/v3/payments/'):
            self.reply(404, {'code': 'not_found'})

    def checkout(self, payment_id):
        payment = payments.get(payment_id)
        if not payment:
            return self.reply(404, {'code': 'not_found'})
        target = html.escape(payment['confirmation']['return_url'], quote=True)
        body = f'''<!doctype html><html lang="ru"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>Тестовая оплата</title>
<style>body{{font:18px system-ui;max-width:540px;margin:60px auto;padding:24px}}button,a{{display:inline-block;padding:14px;margin:8px 8px 8px 0}}button{{cursor:pointer}}</style>
<h1>Тестовая оплата</h1><p>Локальный mock ЮKassa. Деньги не списываются.</p><p>{html.escape(payment['description'])}</p><p>{payment['amount']['value']} ₽</p>
<form method="post" action="/checkout/{payment_id}?outcome=succeeded"><button>Подтвердить оплату</button></form>
<form method="post" action="/checkout/{payment_id}?outcome=canceled"><button>Отклонить оплату</button></form><a href="{target}">Вернуться к вакансии</a></html>'''
        self.reply(200, body, 'text/html')

    def do_POST(self):
        path = urlsplit(self.path).path
        try:
            if path.startswith('/checkout/'):
                payment_id = path.rsplit('/', 1)[-1]
                outcome = parse_qs(urlsplit(self.path).query).get('outcome', [''])[0]
                with lock:
                    payment = payments.get(payment_id)
                    if not payment or outcome not in ('succeeded', 'canceled'):
                        return self.reply(400, {'code': 'invalid_request'})
                    if payment['status'] == 'pending':
                        payment['status'] = outcome
                        payment['paid'] = outcome == 'succeeded'
                self.send_response(303)
                self.send_header('Location', payment['confirmation']['return_url'])
                self.end_headers()
                return
            if path == '/__admin/config':
                body = self.read_body()
                settings.update(status=int(body.get('status', 200)), delay=float(body.get('delay', 0)))
                return self.reply(200, settings)
            if path != '/v3/payments':
                return self.reply(404, {'code': 'not_found'})
            if not self.before_api():
                return
            body = self.read_body()
            key = self.headers.get('Idempotence-Key', '')
            if not key or len(key) > 64:
                return self.reply(400, {'code': 'invalid_request'})
            with lock:
                if key in keys:
                    previous, payment_id = keys[key]
                    if previous != body:
                        return self.reply(400, {'code': 'invalid_request'})
                    return self.reply(200, payments[payment_id])
                if body['amount']['currency'] != 'RUB' or body['capture'] is not True or body['confirmation']['type'] != 'redirect':
                    return self.reply(400, {'code': 'invalid_request'})
                payment_id = str(uuid.uuid4())
                origin = os.environ.get('MOCK_PUBLIC_URL', f'http://127.0.0.1:{self.server.server_port}')
                payment = dict(body, id=payment_id, status='pending', paid=False, test=True)
                payment['confirmation'] = dict(body['confirmation'], confirmation_url=origin + '/checkout/' + payment_id)
                payments[payment_id] = payment
                keys[key] = (body, payment_id)
                self.reply(200, payment)
        except (ValueError, KeyError, TypeError):
            self.reply(400, {'code': 'invalid_request'})


if __name__ == '__main__':
    server = ThreadingHTTPServer(('0.0.0.0', int(os.environ.get('PORT', '8090'))), Handler)
    print(server.server_port, flush=True)
    server.serve_forever()
