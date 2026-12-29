// Généré par Atelier. Lit Resources/story.json :
//   Atelier.Story story = Atelier.Story.Load();
//   Atelier.Scene scene = story.First;
//   Atelier.Scene next = story.Next(scene.choices[0]);   // null : cette scène reste à écrire
using System;
using System.Collections.Generic;
using UnityEngine;

namespace Atelier
{
    [Serializable]
    public class Story
    {
        public int version;
        public string title;
        public string pitch;
        public string format;
        public string start;
        public bool complete;
        public List<Element> elements = new List<Element>();
        public List<Scene> scenes = new List<Scene>();
        public List<string> left = new List<string>();

        public Scene First => Find(start);

        public Scene Find(string id) => string.IsNullOrEmpty(id) ? null : scenes.Find(scene => scene.id == id);

        public Scene Next(Choice choice) => Find(choice.toId);

        public static Story Load(string resource = "story")
        {
            TextAsset file = Resources.Load<TextAsset>(resource);
            if (file == null) throw new InvalidOperationException("Resources/" + resource + ".json introuvable");
            return JsonUtility.FromJson<Story>(file.text);
        }
    }

    /// <summary>kind : core, character, place, rule, decision ou gap.</summary>
    [Serializable]
    public class Element
    {
        public string kind;
        public string title;
        public string content;
        public bool certain;
        public bool fromAgent;
    }

    [Serializable]
    public class Scene
    {
        public string id;
        public string title;
        public string summary;
        public string place;
        public List<string> who = new List<string>();
        public string wants;
        public string changes;
        public int act;
        public string sequence;
        public string notes;
        // La description ; vide si la scène n'est pas encore décrite.
        public string opening;   // ce qui se passe avant
        public string trigger;   // ce qui déclenche la scène
        public string shifts;    // ce qui change dans le décor
        public string mood;      // ambiance
        public string setting;   // décor
        public string play;      // ce que fait le joueur
        public string outfits;   // tenues
        public string props;     // objets et outils
        public string weapons;   // armes
        public string sounds;    // sons
        public bool isEnding;
        public List<Choice> choices = new List<Choice>();
    }

    [Serializable]
    public class Choice
    {
        public string label;
        public string toId;
        public string toTitle;
    }
}
