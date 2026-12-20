Repository revision: {{shortSha}}
Question: {{question}}

{{#evidence}}
<evidence id="{{id}}" path="{{path}}" lines="{{startLine}}-{{endLine}}"{{#symbol}} symbol="{{symbol}}"{{/symbol}}{{#via}} via="{{via}}"{{/via}}>
{{content}}
</evidence>
{{/evidence}}
