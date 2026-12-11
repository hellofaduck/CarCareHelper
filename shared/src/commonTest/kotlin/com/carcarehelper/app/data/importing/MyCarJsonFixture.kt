package com.carcarehelper.app.data.importing

/**
 * The anonymized MyCar JSON backup fixture that used to live at
 * app/src/test/resources/import/mycar-anonymized.json, embedded in source
 * because common tests have no resource-reading API (Kotlin/Native has no
 * classloader). One car with tasks, odometer/service/other/fuel events,
 * two wear parts, two tire sets and one Note — the shape of real exports.
 */
internal val MYCAR_ANONYMIZED_JSON: String =
    """
    {
      "CarsData": [
        {
          "car": {
            "mark": "Volgoda",
            "model": "Sigma 2.4",
            "year": "2018",
            "vin": "X0S1GM4A2018F1CT10",
            "sts": "77АБ123456",
            "probeg": "43730",
            "osago": "Страховая Фикция+ (номер полиса не сохранён)",
            "kasko": "Финт Страхование с 15.03.2026 по 14.03.2027",
            "number": "А123ВС77"
          },
          "tasks": [
            {
              "name": "Замена масла ДВС",
              "type": "Обслуживание",
              "task_date": "2026-12-01",
              "task_probeg": "45000",
              "done": false,
              "adress": "Сервис Фикция, г. Волжск"
            }
          ],
          "events": [
            {
              "event": "probeg",
              "date": "2026-11-05T12:08",
              "probeg": "43730"
            },
            {
              "event": "probeg",
              "date": "2026-06-10T09:30",
              "probeg": 39100
            },
            {
              "event": "service",
              "date": "2026-06-08T16:20",
              "name": "Четвёртое ТО",
              "type": "ТО",
              "adress": "Сервис Фикция, г. Волжск",
              "probeg": "38950",
              "wallet": "18400",
              "detailes": [
                {
                  "e": "work",
                  "n": "Замена масла и фильтров",
                  "p": 6000
                },
                {
                  "e": "work",
                  "n": "Диагностика подвески",
                  "p": 2400
                },
                {
                  "n": "Фильтр масляный Фикция",
                  "p": 1200,
                  "q": 1,
                  "s": 1200
                }
              ]
            },
            {
              "event": "other",
              "date": "2025-09-12T10:00",
              "name": "Мойка и химчистка",
              "probeg": "33000",
              "wallet": "1500",
              "profit": ""
            },
            {
              "event": "fuel",
              "date": "2026-06-08T18:40",
              "probeg": "39000",
              "wallet": "3200",
              "type": "АИ-95"
            },
            {
              "event": "detail",
              "name": "Аккумулятор Фикция 60Ач",
              "type": "Запчасть",
              "season": "false",
              "archive": false,
              "dateEnd": 3,
              "probegEnd": "60000",
              "a": "AB-60-777",
              "m": "ФикцияПартс",
              "history": [
                {
                  "date": "2025-05-10",
                  "event": "install",
                  "probeg": 30000
                }
              ]
            },
            {
              "event": "detail",
              "name": "Колодки тормозные передние",
              "type": "Запчасть",
              "season": "false",
              "archive": true,
              "dateEnd": "2",
              "probegEnd": "40000",
              "history": [
                {
                  "date": "2024-03-01",
                  "event": "install",
                  "probeg": "18000"
                },
                {
                  "date": "2025-08-20",
                  "event": "remove",
                  "probeg": "32400"
                }
              ]
            },
            {
              "event": "detail",
              "name": "ФикцияСпорт 205/55 R16",
              "type": "Tires",
              "season": "summer",
              "archive": false,
              "dateEnd": 5,
              "probegEnd": "50000",
              "history": [
                {
                  "date": "2025-04-15",
                  "event": "install",
                  "probeg": 30500
                },
                {
                  "date": "2025-10-10",
                  "event": "remove",
                  "probeg": "36200"
                }
              ]
            },
            {
              "event": "detail",
              "name": "ФикцияАйс 205/55 R16",
              "type": "Tires",
              "season": "winter",
              "archive": false,
              "dateEnd": 6,
              "probegEnd": "60000",
              "history": [
                {
                  "date": "2025-10-10",
                  "event": "install",
                  "probeg": "36200"
                }
              ]
            }
          ]
        }
      ],
      "Stock": [],
      "Notes": [
        {
          "note": "Тестовая заметка, к импорту не относится"
        }
      ]
    }
    """.trimIndent()
