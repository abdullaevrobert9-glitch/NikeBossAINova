NIKEBOSS AI — NOVA ANDROID CLIENT (GitHub Actions)

ЧТО ЭТО
Нативный Android-клиент на Kotlin + Jetpack Compose. APK собирается GitHub Actions.
Клиент подключается к Nova Core, который пока запускается локально в Termux на том же телефоне:
http://127.0.0.1:8765

ВАЖНО ПЕРЕД СБОРКОЙ
1. Сначала запусти текущий Groq backend в Termux:
   cd ~/NikeBossAI_Nova_Groq
   python server.py
2. Не встраивай Groq API key в Android APK. Ключ остаётся только в .env на Termux.
3. APK — нативный клиент; он не включает Python-сервер внутрь себя и пока не содержит плавающий overlay.

КАК ПОЛУЧИТЬ APK
1. Создай пустой GitHub-репозиторий, например NikeBossAI-Nova.
2. Загрузи в репозиторий все файлы и папки из этого архива (в корень репозитория).
3. Открой GitHub → Actions → Build NikeBoss AI Nova APK → Run workflow.
   Workflow также запускается автоматически при push в main/master.
4. Дождись зелёной галочки.
5. Открой завершённый запуск workflow → Artifacts → NikeBossAI-Nova-debug.
6. Скачай ZIP артефакта, распакуй и установи app-debug.apk на Android.

КАК ПОЛЬЗОВАТЬСЯ
1. На телефоне запусти Termux backend командой python server.py.
2. Открой установленное приложение NikeBoss AI — Nova.
3. Отправляй текст или нажми микрофон и дай разрешение.
4. Ответы идут через локальный Nova Core → Groq.

ПРИМЕЧАНИЕ
Этот первый нативный клиент — стартовая версия. Для работы на другом устройстве или без Termux
нужно развернуть Nova Core на сервере и добавить настройку адреса backend.
Floating Island поверх других приложений, фоновый wake word, MAX и Music — следующие этапы.
