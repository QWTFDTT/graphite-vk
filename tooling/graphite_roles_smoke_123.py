import pathlib,sys,time
import graphite_update_smoke_111 as ui
ui.OUT=pathlib.Path('docs/qa/1.2.3');ui.OUT.mkdir(parents=True,exist_ok=True)
try:
 ui.clean_install(sys.argv[1]);ui.wait_text('Я пользователь');ui.shot('01-roles')
 assert ui.tap('Я пользователь');ui.wait_text('Ваша подписка');ui.shot('02-user-subscription')
 assert 'Вход VK на вашем устройстве не нужен' in ui.texts()
 assert ui.tap('Позже');ui.wait_text('GRAPHITE');ui.shot('03-user-home')
 home=ui.texts()
 for forbidden in ['Аккаунт VK','Звонки VK','Подготовить','Войдите для','Выдано:']:
  assert forbidden not in home,'Subscriber home contains '+forbidden
 assert ui.tap('Настройки');ui.wait_text('Graphite 1.2.3');ui.shot('04-user-settings')
 assert 'Потоки на звонок' not in ui.texts()
 assert ui.tap('Режим: пользователь');assert ui.tap('Я администратор');ui.wait_text('Нажмите большую кнопку');ui.shot('05-admin-vpn')
 assert ui.tap('VPN')
 assert ui.tap('Настройки');ui.wait_text('Профиль VPN')
 assert 'Выбрать подписку для VPN' in ui.texts()
 assert ui.tap('Выбрать подписку для VPN');ui.wait_text('Ваша подписка');ui.shot('06-admin-profile-dialog')
 assert ui.tap('Позже');ui.wait_text('Профиль VPN')
 assert ui.tap('Админка');ui.wait_text('Подключите VPS');ui.shot('06-admin-home')
 assert 'Свой VPS' not in ui.texts(),'VPS wizard opened automatically'
 assert 'Аккаунт VK' not in ui.texts()
 assert 'Звонки VK' not in ui.texts()
 assert ui.tap('VPN'),'Administrator lost VPN tab'
 ui.wait_text('Нажмите большую кнопку')
 assert 'Аккаунт VK' not in ui.texts()
 assert ui.tap('Админка')
 assert ui.tap('Подключить сервер');ui.wait_text('Свой VPS');ui.shot('07-explicit-admin-setup')
 assert ui.tap('Закрыть');assert ui.tap('Настройки');assert ui.tap('Админка');time.sleep(2)
 assert 'Свой VPS' not in ui.texts(),'VPS wizard reopened on tab return'
 ui.shot('08-no-wizard-reopen')
 assert 'FATAL EXCEPTION' not in ui.adb('logcat','-d','-s','AndroidRuntime:E')
 (ui.OUT/'android-role-result.txt').write_text('PASS: Android 36 clean-install user/subscription/settings + separate administrator VPN and admin tabs without local VK login + explicit server setup/no-reopen; no VK login or working VPN traffic claimed.\n')
except BaseException:
 ui.shot('failure');(ui.OUT/'failure-ui.txt').write_text(ui.texts());raise
